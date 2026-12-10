import argparse
import json
import os
from pathlib import Path

import numpy as np
from PIL import Image
import torch
import torch.nn as nn
import torch.nn.functional as F
from torch.utils.data import Dataset, DataLoader


IMAGE_EXTENSIONS = {".png", ".jpg", ".jpeg", ".tif", ".tiff"}


def build_image_mask_pairs(image_dir: Path, mask_dir: Path, split: str):
    """Return deterministic, unambiguous image/mask pairs using audit-compatible rules."""
    if not image_dir.is_dir() or not mask_dir.is_dir():
        raise FileNotFoundError(
            f"Missing image/mask directory for {split}: {image_dir} | {mask_dir}"
        )

    image_by_stem = {}
    for path in sorted(image_dir.rglob("*")):
        if path.is_file() and path.suffix.lower() in IMAGE_EXTENSIONS:
            image_by_stem.setdefault(path.stem.casefold(), []).append(path)

    mask_by_stem = {}
    for path in sorted(mask_dir.rglob("*")):
        if path.is_file() and path.name.casefold().endswith("_mask.png"):
            stem = path.name[:-len("_mask.png")].casefold()
            mask_by_stem.setdefault(stem, []).append(path)

    duplicate_images = {key: paths for key, paths in image_by_stem.items() if len(paths) != 1}
    duplicate_masks = {key: paths for key, paths in mask_by_stem.items() if len(paths) != 1}
    missing_masks = sorted(set(image_by_stem) - set(mask_by_stem))
    orphan_masks = sorted(set(mask_by_stem) - set(image_by_stem))
    if duplicate_images or duplicate_masks or missing_masks or orphan_masks:
        def examples(mapping):
            return {key: [str(path) for path in paths[:5]] for key, paths in list(mapping.items())[:10]}
        raise RuntimeError(
            f"{split}: ambiguous or incomplete image/mask pairing; "
            f"duplicate_images={examples(duplicate_images)}, "
            f"duplicate_masks={examples(duplicate_masks)}, "
            f"missing_masks={missing_masks[:10]}, orphan_masks={orphan_masks[:10]}"
        )

    return [
        (image_by_stem[key][0], mask_by_stem[key][0])
        for key in sorted(image_by_stem)
    ]


class StenosisDataset(Dataset):
    def __init__(self, root: Path, split: str):
        self.image_dir = root / split / "images"
        self.mask_dir = root / split / "masks"
        self.samples = build_image_mask_pairs(self.image_dir, self.mask_dir, split)
        if not self.samples:
            raise RuntimeError(f"No image-mask pairs found for {split}")
        print(f"{split.upper()}_SAMPLES={len(self.samples)}", flush=True)

    def __len__(self):
        return len(self.samples)

    def __getitem__(self, index):
        image_path, mask_path = self.samples[index]
        with Image.open(image_path) as source_image, Image.open(mask_path) as source_mask:
            if source_image.size != source_mask.size:
                raise ValueError(
                    f"Image/mask dimensions differ for {image_path}: "
                    f"{source_image.size} vs {source_mask.size}"
                )
            image = source_image.convert("L").resize((512, 512), Image.Resampling.BILINEAR)
            mask = source_mask.convert("L").resize((512, 512), Image.Resampling.NEAREST)
        image_array = np.asarray(image, dtype=np.float32) / 255.0
        mask_array = (np.asarray(mask, dtype=np.float32) > 0).astype(np.float32)
        image_tensor = torch.from_numpy(image_array).unsqueeze(0)
        mask_tensor = torch.from_numpy(mask_array).unsqueeze(0)
        return image_tensor, mask_tensor


class DoubleConv(nn.Module):
    def __init__(self, in_ch, out_ch):
        super().__init__()
        self.layers = nn.Sequential(
            nn.Conv2d(in_ch, out_ch, 3, padding=1),
            nn.BatchNorm2d(out_ch),
            nn.ReLU(inplace=True),
            nn.Conv2d(out_ch, out_ch, 3, padding=1),
            nn.BatchNorm2d(out_ch),
            nn.ReLU(inplace=True),
        )

    def forward(self, x):
        return self.layers(x)


class UNet(nn.Module):
    # Architecture from the notebook's CPU training section.
    def __init__(self):
        super().__init__()
        self.enc1 = DoubleConv(1, 16)
        self.enc2 = DoubleConv(16, 32)
        self.enc3 = DoubleConv(32, 64)
        self.enc4 = DoubleConv(64, 128)
        self.pool = nn.MaxPool2d(2)
        self.middle = DoubleConv(128, 256)
        self.up4 = DoubleConv(256 + 128, 128)
        self.up3 = DoubleConv(128 + 64, 64)
        self.up2 = DoubleConv(64 + 32, 32)
        self.up1 = DoubleConv(32 + 16, 16)
        self.final = nn.Conv2d(16, 1, 1)

    def forward(self, x):
        e1 = self.enc1(x)
        e2 = self.enc2(self.pool(e1))
        e3 = self.enc3(self.pool(e2))
        e4 = self.enc4(self.pool(e3))
        middle = self.middle(self.pool(e4))
        x = F.interpolate(middle, size=e4.shape[2:], mode="bilinear", align_corners=False)
        x = self.up4(torch.cat([x, e4], dim=1))
        x = F.interpolate(x, size=e3.shape[2:], mode="bilinear", align_corners=False)
        x = self.up3(torch.cat([x, e3], dim=1))
        x = F.interpolate(x, size=e2.shape[2:], mode="bilinear", align_corners=False)
        x = self.up2(torch.cat([x, e2], dim=1))
        x = F.interpolate(x, size=e1.shape[2:], mode="bilinear", align_corners=False)
        x = self.up1(torch.cat([x, e1], dim=1))
        return self.final(x)


def dice_loss(logits, targets):
    probs = torch.sigmoid(logits)
    smooth = 1e-6
    intersection = (probs * targets).sum()
    total = probs.sum() + targets.sum()
    return 1.0 - (2.0 * intersection + smooth) / (total + smooth)


def dice_score(logits, targets):
    predictions = (torch.sigmoid(logits) > 0.5).float()
    smooth = 1e-6
    intersection = (predictions * targets).sum()
    total = predictions.sum() + targets.sum()
    return (2.0 * intersection + smooth) / (total + smooth)


def evaluate(model, loader, criterion, device):
    model.eval()
    total_loss = 0.0
    total_dice = 0.0
    total_samples = 0
    with torch.no_grad():
        for images, masks in loader:
            images = images.to(device).float()
            masks = masks.to(device).float()
            outputs = model(images)
            batch_size = images.size(0)
            batch_loss = criterion(outputs, masks) + dice_loss(outputs, masks)
            total_loss += batch_loss.item() * batch_size
            for index in range(batch_size):
                total_dice += dice_score(outputs[index:index + 1], masks[index:index + 1]).item()
            total_samples += batch_size
    return total_loss / total_samples, total_dice / total_samples


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--data", default="data/stenosis_binary_dataset")
    parser.add_argument("--output", default="outputs")
    parser.add_argument("--epochs", type=int, default=10)
    parser.add_argument("--batch-size", type=int, default=2)
    parser.add_argument("--patience", type=int, default=4)
    args = parser.parse_args()

    torch.set_num_threads(2)
    device = torch.device("cpu")
    root = Path(args.data)
    output_dir = Path(args.output)
    output_dir.mkdir(parents=True, exist_ok=True)

    train_ds = StenosisDataset(root, "train")
    val_ds = StenosisDataset(root, "val")
    test_ds = StenosisDataset(root, "test")
    train_loader = DataLoader(train_ds, batch_size=args.batch_size, shuffle=True, num_workers=0)
    val_loader = DataLoader(val_ds, batch_size=args.batch_size, shuffle=False, num_workers=0)
    test_loader = DataLoader(test_ds, batch_size=args.batch_size, shuffle=False, num_workers=0)

    model = UNet().to(device)
    criterion = nn.BCEWithLogitsLoss()
    optimizer = torch.optim.Adam(model.parameters(), lr=0.0001)
    best_dice = -1.0
    best_epoch = 0
    epochs_without_improvement = 0
    history = []

    print("DEVICE=cpu", flush=True)
    print(f"MODEL_PARAMETERS={sum(p.numel() for p in model.parameters())}", flush=True)
    print(f"TRAIN_BATCHES={len(train_loader)} VALIDATION_BATCHES={len(val_loader)} TEST_BATCHES={len(test_loader)}", flush=True)

    for epoch in range(args.epochs):
        model.train()
        total_loss = 0.0
        for step, (images, masks) in enumerate(train_loader, start=1):
            images = images.to(device).float()
            masks = masks.to(device).float()
            optimizer.zero_grad()
            outputs = model(images)
            loss = criterion(outputs, masks) + dice_loss(outputs, masks)
            loss.backward()
            optimizer.step()
            total_loss += loss.item()
            if step % 50 == 0:
                print(f"EPOCH={epoch + 1}/{args.epochs} STEP={step}/{len(train_loader)} LOSS={loss.item():.5f}", flush=True)

        train_loss = total_loss / len(train_loader)
        val_loss, val_dice = evaluate(model, val_loader, criterion, device)
        row = {"epoch": epoch + 1, "train_loss": train_loss, "val_loss": val_loss, "val_dice": val_dice}
        history.append(row)
        print(json.dumps(row), flush=True)

        if val_dice > best_dice:
            best_dice = val_dice
            best_epoch = epoch + 1
            epochs_without_improvement = 0
            torch.save(model.state_dict(), output_dir / "stenosis_unet_best.pth")
            print(f"BEST_CHECKPOINT_SAVED val_dice={best_dice:.6f}", flush=True)
        else:
            epochs_without_improvement += 1
            print(f"NO_VALIDATION_IMPROVEMENT count={epochs_without_improvement}/{args.patience}", flush=True)
            if epochs_without_improvement >= args.patience:
                print("EARLY_STOPPING_TRIGGERED", flush=True)
                break

    model.load_state_dict(torch.load(output_dir / "stenosis_unet_best.pth", map_location=device))
    test_loss, test_dice = evaluate(model, test_loader, criterion, device)
    metrics = {
        "model": "U-Net",
        "input_channels": 1,
        "image_size": [512, 512],
        "base_channels": [16, 32, 64, 128, 256],
        "epochs_requested": args.epochs,
        "epochs_completed": len(history),
        "best_epoch": best_epoch,
        "early_stopping_patience": args.patience,
        "batch_size": args.batch_size,
        "optimizer": "Adam",
        "learning_rate": 0.0001,
        "loss": "BCEWithLogitsLoss + DiceLoss",
        "best_validation_dice": best_dice,
        "test_loss": test_loss,
        "test_dice": test_dice,
        "history": history,
    }
    (output_dir / "metrics.json").write_text(json.dumps(metrics, indent=2), encoding="utf-8")
    print("TRAINING_COMPLETED", flush=True)
    print(json.dumps(metrics, indent=2), flush=True)


if __name__ == "__main__":
    main()
