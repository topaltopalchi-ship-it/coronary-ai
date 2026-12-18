#!/usr/bin/env python3
"""Fine-tune a Stenoz U-Net from a patient-separated teacher-label manifest.

This script creates a CANDIDATE checkpoint only. It never overwrites the
bundled production model. Teacher-generated masks are pseudo-labels, not
clinical ground truth; candidate promotion requires independent review.
"""
from __future__ import annotations

import argparse
import csv
import json
import random
from pathlib import Path

import numpy as np
from PIL import Image
import torch
import torch.nn as nn
import torch.nn.functional as F
from torch.utils.data import DataLoader, Dataset
from huggingface_hub import hf_hub_download

from export_stenoz_onnx import UNet


def load_gray(path: Path, size: int) -> torch.Tensor:
    image = Image.open(path).convert("L").resize((size, size), Image.Resampling.BILINEAR)
    array = np.asarray(image, dtype=np.float32)
    lo, hi = float(array.min()), float(array.max())
    array = (array - lo) / max(hi - lo, 1e-6)
    return torch.from_numpy(array[None, ...])


def load_mask(path: Path, size: int) -> torch.Tensor:
    image = Image.open(path).convert("L").resize((size, size), Image.Resampling.NEAREST)
    array = (np.asarray(image, dtype=np.float32) >= 128).astype(np.float32)
    return torch.from_numpy(array[None, ...])


def load_valid_mask(path: Path | None, size: int) -> torch.Tensor:
    if path is None:
        return torch.ones((1, size, size), dtype=torch.float32)
    image = Image.open(path).convert("L").resize((size, size), Image.Resampling.NEAREST)
    array = (np.asarray(image, dtype=np.float32) >= 128).astype(np.float32)
    return torch.from_numpy(array[None, ...])


class ManifestDataset(Dataset):
    def __init__(self, rows, root: Path, size: int):
        self.rows, self.root, self.size = rows, root, size

    def __len__(self):
        return len(self.rows)

    def __getitem__(self, index):
        row = self.rows[index]
        image = load_gray(self.root / row["image_path"], self.size)
        mask = load_mask(self.root / row["mask_path"], self.size)
        valid_rel = (row.get("valid_mask_path") or "").strip()
        valid_path = self.root / valid_rel if valid_rel else None
        if valid_path is not None and (self.root not in valid_path.resolve().parents or not valid_path.is_file()):
            raise ValueError(f"Missing or unsafe valid_mask_path: {valid_rel}")
        valid = load_valid_mask(valid_path, self.size)
        confidence = float(row.get("confidence") or 1.0)
        if not 0.0 < confidence <= 1.0:
            raise ValueError("confidence must be in (0, 1]")
        return image, mask, valid, torch.tensor(confidence, dtype=torch.float32)


def grouped_split(rows, seed: int):
    patients = sorted({r["patient_id"].strip() for r in rows})
    if len(patients) < 5:
        raise ValueError("At least 5 distinct patient_id values are required for leakage-safe splitting.")
    rng = random.Random(seed)
    rng.shuffle(patients)
    n = len(patients)
    n_val = max(1, round(n * 0.15))
    n_test = max(1, round(n * 0.15))
    val_ids = set(patients[:n_val])
    test_ids = set(patients[n_val:n_val + n_test])
    train_ids = set(patients[n_val + n_test:])
    if not train_ids:
        raise ValueError("Not enough patients left for training after validation/test split.")
    return (
        [r for r in rows if r["patient_id"].strip() in train_ids],
        [r for r in rows if r["patient_id"].strip() in val_ids],
        [r for r in rows if r["patient_id"].strip() in test_ids],
    )


def dice_scores(logits, target, valid_mask=None, threshold=0.5):
    """Return one valid-pixel Dice score per image, independent of batch composition."""
    if valid_mask is None:
        valid_mask = torch.ones_like(target)
    pred = (torch.sigmoid(logits) >= threshold).float() * valid_mask
    target = target * valid_mask
    dims = (1, 2, 3)
    intersection = (pred * target).sum(dims)
    denom = pred.sum(dims) + target.sum(dims)
    return (2 * intersection + 1e-6) / (denom + 1e-6)


def loss_fn(logits, target, confidence, valid_mask=None):
    if valid_mask is None:
        valid_mask = torch.ones_like(target)
    valid_count = valid_mask.sum((1, 2, 3)).clamp_min(1.0)
    bce_map = F.binary_cross_entropy_with_logits(logits, target, reduction="none")
    bce = (bce_map * valid_mask).sum((1, 2, 3)) / valid_count
    probs = torch.sigmoid(logits) * valid_mask
    target = target * valid_mask
    intersection = (probs * target).sum((1, 2, 3))
    denom = probs.sum((1, 2, 3)) + target.sum((1, 2, 3))
    dice_loss = 1.0 - (2 * intersection + 1e-6) / (denom + 1e-6)
    weights = confidence / confidence.sum().clamp_min(1e-6)
    return ((bce + dice_loss) * weights).sum()


@torch.no_grad()
def evaluate(model, loader, device):
    model.eval()
    score_sum = 0.0
    sample_count = 0
    for images, masks, valid_masks, _ in loader:
        images, masks, valid_masks = images.to(device), masks.to(device), valid_masks.to(device)
        batch_scores = dice_scores(model(images), masks, valid_masks)
        score_sum += float(batch_scores.sum().item())
        sample_count += int(batch_scores.numel())
    # Weight every frame equally; the final partial batch must not count as a full batch.
    return score_sum / sample_count if sample_count else 0.0


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--manifest", required=True, help="CSV with image_path,mask_path,patient_id[,confidence]")
    parser.add_argument("--data-root", required=True)
    parser.add_argument("--task", choices=("stenosis", "vessel"), required=True)
    parser.add_argument("--output-dir", default="artifacts/unet-candidates")
    parser.add_argument("--repo-id", default="uzbtrust/stenoz-coronary-stenosis-unet")
    parser.add_argument("--epochs", type=int, default=30)
    parser.add_argument("--patience", type=int, default=6)
    parser.add_argument("--batch-size", type=int, default=4)
    parser.add_argument("--learning-rate", type=float, default=1e-5)
    parser.add_argument("--size", type=int, default=512)
    parser.add_argument("--seed", type=int, default=20261217)
    parser.add_argument("--label-source", choices=("teacher_pseudo_labels", "existing_annotations"), default="teacher_pseudo_labels", help="Provenance of masks in the manifest")
    args = parser.parse_args()
    if args.epochs < 1 or args.patience < 1 or args.batch_size < 1:
        raise SystemExit("epochs, patience, and batch-size must be positive")

    random.seed(args.seed)
    np.random.seed(args.seed)
    torch.manual_seed(args.seed)
    root = Path(args.data_root).resolve()
    with open(args.manifest, newline="", encoding="utf-8") as handle:
        rows = list(csv.DictReader(handle))
    required = {"task", "image_path", "mask_path", "patient_id"}
    if not rows or not required.issubset(rows[0]):
        raise SystemExit(f"Manifest must contain columns: {sorted(required)}")
    for row in rows:
        if row["task"].strip().lower() != args.task:
            raise SystemExit(f"Manifest task {row['task']!r} does not match requested --task {args.task!r}.")
        if not row["patient_id"].strip():
            raise SystemExit("Every row must have a non-empty patient_id for patient-wise splitting.")
        for field in ("image_path", "mask_path", "valid_mask_path"):
            relative = (row.get(field) or "").strip()
            if not relative:
                if field == "valid_mask_path":
                    continue
                raise SystemExit(f"Manifest field {field} is empty.")
            path = (root / relative).resolve()
            if root not in path.parents or not path.is_file():
                raise SystemExit(f"Missing or unsafe {field}: {relative}")

    train_rows, val_rows, test_rows = grouped_split(rows, args.seed)
    train_ds = ManifestDataset(train_rows, root, args.size)
    val_ds = ManifestDataset(val_rows, root, args.size)
    test_ds = ManifestDataset(test_rows, root, args.size)
    train_loader = DataLoader(train_ds, batch_size=args.batch_size, shuffle=True, num_workers=0)
    val_loader = DataLoader(val_ds, batch_size=args.batch_size, shuffle=False, num_workers=0)
    test_loader = DataLoader(test_ds, batch_size=args.batch_size, shuffle=False, num_workers=0)

    filename = "unet_stenosis.pt" if args.task == "stenosis" else "unet_vessel.pt"
    source_path = hf_hub_download(repo_id=args.repo_id, filename=filename)
    checkpoint = torch.load(source_path, map_location="cpu", weights_only=False)
    base = int(checkpoint.get("base", 32 if args.task == "stenosis" else 24))
    model = UNet(base)
    model.load_state_dict(checkpoint["state"], strict=True)
    device = torch.device("cuda" if torch.cuda.is_available() else "cpu")
    model.to(device)
    optimizer = torch.optim.AdamW(model.parameters(), lr=args.learning_rate, weight_decay=1e-4)

    baseline_val = evaluate(model, val_loader, device)
    best_val = baseline_val
    best_state = None
    stale = 0
    history = []
    for epoch in range(1, args.epochs + 1):
        model.train()
        train_losses = []
        for images, masks, valid_masks, confidence in train_loader:
            images = images.to(device)
            masks = masks.to(device)
            valid_masks = valid_masks.to(device)
            confidence = confidence.to(device)
            optimizer.zero_grad(set_to_none=True)
            loss = loss_fn(model(images), masks, confidence, valid_masks)
            loss.backward()
            torch.nn.utils.clip_grad_norm_(model.parameters(), 1.0)
            optimizer.step()
            train_losses.append(float(loss.item()))
        val_dice = evaluate(model, val_loader, device)
        history.append({"epoch": epoch, "train_loss": float(np.mean(train_losses)), "val_dice": val_dice})
        print(json.dumps(history[-1]), flush=True)
        if val_dice > best_val + 1e-4:
            best_val = val_dice
            best_state = {k: v.detach().cpu().clone() for k, v in model.state_dict().items()}
            stale = 0
        else:
            stale += 1
            if stale >= args.patience:
                break

    output = Path(args.output_dir)
    output.mkdir(parents=True, exist_ok=True)
    if best_state is not None:
        model.load_state_dict(best_state, strict=True)
    test_dice = evaluate(model, test_loader, device)
    improved = best_state is not None and best_val > baseline_val + 0.005
    report = {
        "task": args.task,
        "source_checkpoint": filename,
        "device": str(device),
        "split_groups_total": len({r["patient_id"] for r in rows}),
        "split_group_note": "For CARDIAG conversion, patient_id contains pseudonymous acquisition-center groups, not individual patient identifiers.",
        "samples": {"train": len(train_rows), "validation": len(val_rows), "test": len(test_rows)},
        "baseline_validation_dice": baseline_val,
        "candidate_validation_dice": best_val,
        "candidate_test_dice": test_dice,
        "improved_by_at_least_0_005": improved,
        "promotion": "REVIEW_REQUIRED" if improved else "REJECT_NO_VALIDATED_IMPROVEMENT",
        "label_source": args.label_source,
        "warning": ("Teacher pseudo-label agreement is not clinical ground truth or clinical validation." if args.label_source == "teacher_pseudo_labels" else "Existing paired masks are used as dataset annotations; dataset provenance and patient-level independence still require verification. This is not clinical validation."),
        "history": history,
    }
    if improved:
        candidate = UNet(base)
        candidate.load_state_dict(best_state, strict=True)
        torch.save({"state": best_state, "base": base, "val_dice": best_val,
                    "task": args.task, "label_source": args.label_source}, output / f"{args.task}_candidate.pt")
    (output / f"{args.task}_training_report.json").write_text(json.dumps(report, indent=2), encoding="utf-8")
    print(json.dumps(report, indent=2))
    if not improved:
        raise SystemExit("Candidate did not beat the pretrained baseline by the required margin; no candidate checkpoint promoted.")


if __name__ == "__main__":
    main()
