#!/usr/bin/env python3
"""Synthetic end-to-end smoke test; never reads or modifies the real dataset."""
import tempfile
from pathlib import Path

import torch
import torch.nn.functional as F
from torch.utils.data import DataLoader, TensorDataset

from scripts.train_stenosis_v2 import UNetV2, evaluate, soft_dice_loss


def main():
    torch.manual_seed(7)
    device = torch.device("cpu")
    images = torch.rand(2, 1, 32, 32)
    masks = torch.zeros_like(images)
    masks[:, :, 12:20, 12:20] = 1
    loader = DataLoader(TensorDataset(images, masks), batch_size=2)
    model = UNetV2().to(device)
    optimizer = torch.optim.AdamW(model.parameters(), lr=1e-4)

    model.train()
    batch_images, batch_masks = next(iter(loader))
    optimizer.zero_grad(set_to_none=True)
    logits = model(batch_images.to(device))
    loss = F.binary_cross_entropy_with_logits(logits, batch_masks.to(device)) + soft_dice_loss(logits, batch_masks.to(device))
    if not torch.isfinite(loss):
        raise RuntimeError("Synthetic training loss is not finite")
    loss.backward()
    optimizer.step()

    metrics = evaluate(model, loader, device, threshold=0.5, amp=False)
    if metrics["images"] != 2 or metrics["nonempty_target_dice"] is None:
        raise RuntimeError(f"Synthetic evaluation failed: {metrics}")

    with tempfile.TemporaryDirectory() as tmp:
        checkpoint = Path(tmp) / "smoke.pt"
        torch.save({"model": model.state_dict(), "metrics": metrics}, checkpoint)
        restored = torch.load(checkpoint, map_location=device)
        check_model = UNetV2().to(device)
        check_model.load_state_dict(restored["model"])
        if not checkpoint.is_file():
            raise RuntimeError("Checkpoint was not saved")
        with torch.no_grad():
            output = check_model(images)
        if tuple(output.shape) != tuple(masks.shape):
            raise RuntimeError(f"Reloaded checkpoint output shape mismatch: {output.shape}")

    print("SYNTHETIC_SMOKE_TEST=PASSED")
    print({"loss": float(loss.item()), "metrics": metrics, "checkpoint_reload": "PASSED"})


if __name__ == "__main__":
    main()
