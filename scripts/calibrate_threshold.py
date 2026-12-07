import argparse
import json
from pathlib import Path

import numpy as np
import torch
from torch.utils.data import DataLoader

from train_stenosis import StenosisDataset, UNet
from upload_drive_results import make_drive_client, upload_file

THRESHOLDS = [0.20, 0.30, 0.40, 0.50, 0.60, 0.70, 0.80]


def evaluate_thresholds(model, loader, thresholds, device):
    totals = {t: {"dice": 0.0, "precision": 0.0, "recall": 0.0} for t in thresholds}
    count = 0
    model.eval()
    with torch.no_grad():
        for images, masks in loader:
            images = images.to(device).float()
            masks = masks.to(device) > 0.5
            probs = torch.sigmoid(model(images))
            for t in thresholds:
                pred = probs > t
                dims = (1, 2, 3)
                tp = (pred & masks).sum(dim=dims).float()
                fp = (pred & ~masks).sum(dim=dims).float()
                fn = (~pred & masks).sum(dim=dims).float()
                dice = (2 * tp + 1e-6) / (2 * tp + fp + fn + 1e-6)
                precision = (tp + 1e-6) / (tp + fp + 1e-6)
                recall = (tp + 1e-6) / (tp + fn + 1e-6)
                totals[t]["dice"] += float(dice.sum().item())
                totals[t]["precision"] += float(precision.sum().item())
                totals[t]["recall"] += float(recall.sum().item())
            count += images.size(0)
    return {
        str(t): {metric: value / count for metric, value in totals[t].items()}
        for t in thresholds
    }


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--data", default="data/stenosis_binary_dataset")
    parser.add_argument("--output", default="outputs")
    parser.add_argument(
        "--skip-drive-upload",
        action="store_true",
        help="Keep the calibration JSON locally for GitHub Actions to commit; do not require Drive write access.",
    )
    args = parser.parse_args()

    torch.set_num_threads(2)
    device = torch.device("cpu")
    out = Path(args.output)
    checkpoint = out / "stenosis_unet_best.pth"
    if not checkpoint.is_file():
        raise SystemExit("SAVED_CHECKPOINT_MISSING")

    model = UNet().to(device)
    model.load_state_dict(torch.load(checkpoint, map_location=device, weights_only=True))
    model.eval()

    val_ds = StenosisDataset(Path(args.data), "val")
    test_ds = StenosisDataset(Path(args.data), "test")
    val_loader = DataLoader(val_ds, batch_size=2, shuffle=False, num_workers=0)
    test_loader = DataLoader(test_ds, batch_size=2, shuffle=False, num_workers=0)

    val_results = evaluate_thresholds(model, val_loader, THRESHOLDS, device)
    # Threshold is selected using validation data only; test data is evaluated once
    # at that threshold and at the existing 0.50 baseline.
    best_threshold = max(
        THRESHOLDS,
        key=lambda t: (val_results[str(t)]["dice"], -abs(t - 0.5))
    )
    test_thresholds = sorted(set([0.50, best_threshold]))
    test_results = evaluate_thresholds(model, test_loader, test_thresholds, device)

    result = {
        "purpose": "Validation-only threshold calibration; no model retraining",
        "thresholds_tested_on_validation": THRESHOLDS,
        "validation_macro_metrics_by_threshold": val_results,
        "selected_threshold_from_validation": best_threshold,
        "test_macro_metrics_at_baseline_0_50": test_results["0.5"],
        "test_macro_metrics_at_validation_selected_threshold": test_results[str(best_threshold)],
        "warning": "Do not select a threshold from test metrics. This is research-only and not clinically validated."
    }
    out.mkdir(parents=True, exist_ok=True)
    result_path = out / "threshold_calibration.json"
    result_path.write_text(json.dumps(result, indent=2), encoding="utf-8")
    print("=== VALIDATION THRESHOLD CALIBRATION ===", flush=True)
    for t in THRESHOLDS:
        row = val_results[str(t)]
        print(f"VAL threshold={t:.2f} dice={row['dice']:.6f} precision={row['precision']:.6f} recall={row['recall']:.6f}", flush=True)
    print(f"SELECTED_THRESHOLD_FROM_VALIDATION={best_threshold:.2f}", flush=True)
    print(f"TEST_BASELINE_0_50={json.dumps(test_results['0.5'])}", flush=True)
    print(f"TEST_VALIDATION_SELECTED={json.dumps(test_results[str(best_threshold)])}", flush=True)

    if args.skip_drive_upload:
        print("DRIVE_UPLOAD_SKIPPED_REPORT_READY_FOR_GIT", flush=True)
    else:
        drive = make_drive_client()
        upload_file(drive, result_path)
    print("THRESHOLD_CALIBRATION_COMPLETED", flush=True)


if __name__ == "__main__":
    main()
