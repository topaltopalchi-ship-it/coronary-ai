#!/usr/bin/env python3
"""GPU-aware U-Net training with fail-closed dataset checks and validation-only threshold calibration."""
import argparse
import json
import random
import subprocess
import sys
from pathlib import Path

import numpy as np
from PIL import Image
import torch
import torch.nn as nn
import torch.nn.functional as F
from torch.utils.data import DataLoader, Dataset


def seed_everything(seed: int) -> None:
    random.seed(seed)
    np.random.seed(seed)
    torch.manual_seed(seed)
    if torch.cuda.is_available():
        torch.cuda.manual_seed_all(seed)


class StenosisDataset(Dataset):
    def __init__(self, root: Path, split: str, augment: bool = False):
        self.root = root
        self.split = split
        self.augment = augment
        image_dir, mask_dir = root / split / "images", root / split / "masks"
        if not image_dir.is_dir() or not mask_dir.is_dir():
            raise FileNotFoundError(f"Missing {split} image/mask directories")
        image_extensions = {".png", ".jpg", ".jpeg", ".tif", ".tiff"}
        images = sorted(
            p for p in image_dir.rglob("*")
            if p.is_file() and p.suffix.lower() in image_extensions
        )
        mask_paths = sorted(
            p for p in mask_dir.rglob("*")
            if p.is_file() and p.name.lower().endswith("_mask.png")
        )

        def relative_key(path, base, remove_mask_suffix=False):
            key = path.relative_to(base).as_posix().lower()
            if remove_mask_suffix:
                return key[:-9]
            return str(Path(key).with_suffix("")).replace("\\", "/")

        masks = {}
        for path in mask_paths:
            key = relative_key(path, mask_dir, remove_mask_suffix=True)
            if key in masks:
                raise RuntimeError(f"{split}: duplicate mask key: {key}")
            masks[key] = path

        image_keys = {}
        for path in images:
            key = relative_key(path, image_dir)
            if key in image_keys:
                raise RuntimeError(f"{split}: duplicate image key: {key}")
            image_keys[key] = path

        if not images or set(image_keys) != set(masks):
            missing = sorted(set(image_keys) - set(masks))[:10]
            orphan = sorted(set(masks) - set(image_keys))[:10]
            raise RuntimeError(
                f"{split}: empty data or image/mask mismatch; "
                f"missing_masks={missing}, orphan_masks={orphan}"
            )
        self.samples = [(image_keys[key], masks[key]) for key in sorted(image_keys)]

    def __len__(self):
        return len(self.samples)

    def __getitem__(self, index):
        image_path, mask_path = self.samples[index]
        with Image.open(image_path) as im, Image.open(mask_path) as ma:
            if im.size != ma.size:
                raise ValueError(f"Dimension mismatch: {image_path.name}")
            image = im.convert("L").resize((512, 512), Image.Resampling.BILINEAR)
            mask = ma.convert("L").resize((512, 512), Image.Resampling.NEAREST)
        x = torch.from_numpy(np.asarray(image, dtype=np.float32).copy()).unsqueeze(0) / 255.0
        y = (torch.from_numpy(np.asarray(mask, dtype=np.uint8).copy()).unsqueeze(0) > 0).float()
        if self.augment:
            # Intensity-only augmentation: preserve vessel geometry and pixel masks.
            if random.random() < 0.8:
                contrast = random.uniform(0.85, 1.15)
                brightness = random.uniform(-0.08, 0.08)
                x = ((x - 0.5) * contrast + 0.5 + brightness).clamp(0, 1)
            if random.random() < 0.35:
                gamma = random.uniform(0.8, 1.2)
                x = x.clamp(1e-5, 1.0).pow(gamma)
            if random.random() < 0.25:
                x = (x + torch.randn_like(x) * random.uniform(0.0, 0.025)).clamp(0, 1)
        return x, y


class DoubleConv(nn.Module):
    def __init__(self, in_ch, out_ch):
        super().__init__()
        groups = 8 if out_ch >= 8 else 1
        self.block = nn.Sequential(
            nn.Conv2d(in_ch, out_ch, 3, padding=1, bias=False),
            nn.GroupNorm(groups, out_ch),
            nn.ReLU(inplace=True),
            nn.Conv2d(out_ch, out_ch, 3, padding=1, bias=False),
            nn.GroupNorm(groups, out_ch),
            nn.ReLU(inplace=True),
        )

    def forward(self, x):
        return self.block(x)


class UNetV2(nn.Module):
    def __init__(self):
        super().__init__()
        self.pool = nn.MaxPool2d(2)
        self.e1 = DoubleConv(1, 16)
        self.e2 = DoubleConv(16, 32)
        self.e3 = DoubleConv(32, 64)
        self.e4 = DoubleConv(64, 128)
        self.mid = DoubleConv(128, 256)
        self.d4 = DoubleConv(384, 128)
        self.d3 = DoubleConv(192, 64)
        self.d2 = DoubleConv(96, 32)
        self.d1 = DoubleConv(48, 16)
        self.out = nn.Conv2d(16, 1, 1)

    def forward(self, x):
        a = self.e1(x)
        b = self.e2(self.pool(a))
        c = self.e3(self.pool(b))
        d = self.e4(self.pool(c))
        z = self.mid(self.pool(d))
        z = self.d4(torch.cat([F.interpolate(z, size=d.shape[-2:], mode="bilinear", align_corners=False), d], 1))
        z = self.d3(torch.cat([F.interpolate(z, size=c.shape[-2:], mode="bilinear", align_corners=False), c], 1))
        z = self.d2(torch.cat([F.interpolate(z, size=b.shape[-2:], mode="bilinear", align_corners=False), b], 1))
        z = self.d1(torch.cat([F.interpolate(z, size=a.shape[-2:], mode="bilinear", align_corners=False), a], 1))
        return self.out(z)


def soft_dice_loss(logits, targets):
    probs = torch.sigmoid(logits)
    dims = (1, 2, 3)
    score = (2 * (probs * targets).sum(dims) + 1e-6) / (probs.sum(dims) + targets.sum(dims) + 1e-6)
    return 1 - score.mean()


def per_image_metrics(logits, targets, threshold):
    pred = torch.sigmoid(logits) >= threshold
    truth = targets >= 0.5
    dims = (1, 2, 3)
    tp = (pred & truth).sum(dims).float()
    fp = (pred & ~truth).sum(dims).float()
    fn = (~pred & truth).sum(dims).float()
    dice = (2 * tp + 1e-7) / (2 * tp + fp + fn + 1e-7)
    precision = (tp + 1e-7) / (tp + fp + 1e-7)
    recall = (tp + 1e-7) / (tp + fn + 1e-7)
    return dice, precision, recall


@torch.no_grad()
def evaluate(model, loader, device, threshold=0.5, amp=False):
    model.eval()
    loss_sum, sample_count = 0.0, 0
    dices, precisions, recalls = [], [], []
    nonempty_dices, nonempty_precisions, nonempty_recalls = [], [], []
    empty_target_false_alarm_images = []
    empty_target_fp_pixels = 0
    empty_target_total_pixels = 0
    for images, masks in loader:
        images, masks = images.to(device), masks.to(device)
        with torch.autocast(device_type=device.type, enabled=amp):
            logits = model(images)
            loss = F.binary_cross_entropy_with_logits(logits, masks) + soft_dice_loss(logits, masks)
        logits = logits.float()
        d, p, r = per_image_metrics(logits, masks, threshold)
        pred = torch.sigmoid(logits) >= threshold
        has_positive_target = (masks >= 0.5).flatten(1).any(dim=1)
        predicted_positive = pred.flatten(1).any(dim=1)
        batch_size = images.shape[0]
        loss_sum += float(loss.item()) * batch_size
        sample_count += batch_size
        dices.extend(d.cpu().tolist())
        precisions.extend(p.cpu().tolist())
        recalls.extend(r.cpu().tolist())
        if has_positive_target.any():
            nonempty_dices.extend(d[has_positive_target].cpu().tolist())
            nonempty_precisions.extend(p[has_positive_target].cpu().tolist())
            nonempty_recalls.extend(r[has_positive_target].cpu().tolist())
        empty = ~has_positive_target
        if empty.any():
            empty_target_false_alarm_images.extend(predicted_positive[empty].float().cpu().tolist())
            empty_predictions = pred[empty]
            empty_target_fp_pixels += int(empty_predictions.sum().item())
            empty_target_total_pixels += int(empty_predictions.numel())
    empty_image_rate = (
        float(np.mean(empty_target_false_alarm_images))
        if empty_target_false_alarm_images else None
    )
    empty_pixel_rate = (
        empty_target_fp_pixels / empty_target_total_pixels
        if empty_target_total_pixels else None
    )
    return {
        "loss": loss_sum / max(sample_count, 1),
        "dice": float(np.mean(dices)),
        "dice_all_images_including_empty_targets": float(np.mean(dices)),
        "precision_all_images_including_empty_targets": float(np.mean(precisions)),
        "recall_all_images_with_empty_target_convention": float(np.mean(recalls)),
        "nonempty_target_dice": float(np.mean(nonempty_dices)) if nonempty_dices else None,
        "nonempty_target_precision": float(np.mean(nonempty_precisions)) if nonempty_precisions else None,
        "nonempty_target_recall": float(np.mean(nonempty_recalls)) if nonempty_recalls else None,
        "empty_target_images": len(empty_target_false_alarm_images),
        "empty_target_image_false_alarm_rate": empty_image_rate,
        "empty_target_pixel_false_positive_rate": empty_pixel_rate,
        "images": len(dices),
    }


@torch.no_grad()
def calibrate_threshold(model, loader, device, amp):
    scores = []
    model.eval()
    for images, masks in loader:
        images, masks = images.to(device), masks.to(device)
        with torch.autocast(device_type=device.type, enabled=amp):
            logits = model(images)
        scores.append((torch.sigmoid(logits.float()).cpu(), masks.cpu()))
    nonempty_count = sum(int((masks >= 0.5).flatten(1).any(dim=1).sum().item()) for _, masks in scores)
    if nonempty_count == 0:
        raise RuntimeError("Threshold calibration blocked: validation split has no nonempty target masks")
    candidates = [round(x, 2) for x in np.arange(0.15, 0.851, 0.05)]
    results = []
    for threshold in candidates:
        values = []
        for probs, masks in scores:
            logits = torch.logit(probs.clamp(1e-6, 1 - 1e-6))
            d, _, _ = per_image_metrics(logits, masks, threshold)
            nonempty = (masks >= 0.5).flatten(1).any(dim=1)
            if nonempty.any():
                values.extend(d[nonempty].tolist())
        results.append({"threshold": threshold, "val_nonempty_target_dice": float(np.mean(values))})
    return max(results, key=lambda row: (row["val_nonempty_target_dice"], -abs(row["threshold"] - 0.5))), results


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--data", default="data/stenosis_binary_dataset")
    parser.add_argument("--audit-report", default="outputs/dataset_audit/dataset_audit.json")
    parser.add_argument("--output", default="outputs/unet_v2")
    parser.add_argument("--epochs", type=int, default=40)
    parser.add_argument("--batch-size", type=int, default=4)
    parser.add_argument("--patience", type=int, default=8)
    parser.add_argument("--workers", type=int, default=2)
    parser.add_argument("--seed", type=int, default=42)
    parser.add_argument("--learning-rate", type=float, default=0.0003)
    args = parser.parse_args()

    # Training is deliberately blocked unless the existing fail-closed audit passes.
    gate = Path(__file__).with_name("validate_training_gate.py")
    subprocess.run([sys.executable, str(gate), "--report", args.audit_report], check=True)

    seed_everything(args.seed)
    device = torch.device("cuda" if torch.cuda.is_available() else "cpu")
    amp = device.type == "cuda"
    root, output = Path(args.data), Path(args.output)
    output.mkdir(parents=True, exist_ok=True)
    train_ds = StenosisDataset(root, "train", augment=True)
    val_ds = StenosisDataset(root, "val")
    test_ds = StenosisDataset(root, "test")
    common = {"batch_size": args.batch_size, "num_workers": args.workers, "pin_memory": amp}
    train_loader = DataLoader(train_ds, shuffle=True, **common)
    val_loader = DataLoader(val_ds, shuffle=False, **common)
    test_loader = DataLoader(test_ds, shuffle=False, **common)

    model = UNetV2().to(device)
    optimizer = torch.optim.AdamW(model.parameters(), lr=args.learning_rate, weight_decay=1e-4)
    scaler = torch.amp.GradScaler("cuda", enabled=amp)
    best_dice, best_epoch, stale = -1.0, 0, 0
    history = []
    print(json.dumps({"device": str(device), "amp": amp, "train": len(train_ds), "val": len(val_ds), "test": len(test_ds)}), flush=True)

    for epoch in range(1, args.epochs + 1):
        model.train()
        running = []
        for images, masks in train_loader:
            images, masks = images.to(device), masks.to(device)
            optimizer.zero_grad(set_to_none=True)
            with torch.autocast(device_type=device.type, enabled=amp):
                logits = model(images)
                loss = F.binary_cross_entropy_with_logits(logits, masks) + soft_dice_loss(logits, masks)
            scaler.scale(loss).backward()
            scaler.step(optimizer)
            scaler.update()
            running.append(float(loss.item()))
        val = evaluate(model, val_loader, device, threshold=0.5, amp=amp)
        row = {"epoch": epoch, "train_loss": float(np.mean(running)), "val": val}
        history.append(row)
        print(json.dumps(row), flush=True)
        selection_score = val["nonempty_target_dice"]
        if selection_score is None:
            raise RuntimeError("Checkpoint selection blocked: validation split has no nonempty target masks")
        if selection_score > best_dice:
            best_dice, best_epoch, stale = selection_score, epoch, 0
            torch.save({"model": model.state_dict(), "epoch": epoch, "val_nonempty_target_dice": best_dice}, output / "best.pt")
        else:
            stale += 1
            if stale >= args.patience:
                print("EARLY_STOPPING", flush=True)
                break

    checkpoint = torch.load(output / "best.pt", map_location=device)
    model.load_state_dict(checkpoint["model"])
    calibrated, sweep = calibrate_threshold(model, val_loader, device, amp)
    test = evaluate(model, test_loader, device, threshold=calibrated["threshold"], amp=amp)
    metrics = {
        "model": "UNetV2_GroupNorm",
        "device": str(device),
        "mixed_precision": amp,
        "seed": args.seed,
        "epochs_completed": len(history),
        "best_epoch_by_val_nonempty_target_dice_at_0_5": best_epoch,
        "best_val_nonempty_target_dice_at_0_5": best_dice,
        "threshold_calibration_objective": "macro Dice on validation images with nonempty target masks only",
        "selected_threshold_from_validation_only": calibrated,
        "validation_threshold_sweep": sweep,
        "test_metrics_once_at_selected_threshold": test,
        "history": history,
        "metric_note": "Checkpoint selection and threshold calibration use macro Dice only on validation images with nonempty target masks. All-image Dice includes empty targets. Empty-target image false-alarm rate is the fraction of empty-target images with any predicted positive pixel; empty-target pixel false-positive rate is the fraction of background pixels predicted positive. All-image precision and recall include the documented empty-target convention; use nonempty-target precision/recall for lesion-mask performance.",
        "warning": "Research metrics only; not clinical validation or a treatment recommendation.",
    }
    (output / "metrics.json").write_text(json.dumps(metrics, indent=2), encoding="utf-8")
    print("TRAINING_COMPLETED", flush=True)
    print(json.dumps(metrics, indent=2), flush=True)


if __name__ == "__main__":
    main()
