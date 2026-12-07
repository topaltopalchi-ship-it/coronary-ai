import argparse
import csv
import json
from collections import Counter
from pathlib import Path

import numpy as np
import torch

from train_stenosis import StenosisDataset, UNet


def main():
    parser = argparse.ArgumentParser(description="Per-image segmentation error analysis on the validation split only.")
    parser.add_argument("--data", default="data/stenosis_binary_dataset")
    parser.add_argument("--checkpoint", default="outputs/stenosis_unet_best.pth")
    parser.add_argument("--output", default="outputs/validation_error_analysis")
    parser.add_argument("--threshold", type=float, default=0.5)
    args = parser.parse_args()

    if not 0.0 < args.threshold < 1.0:
        raise SystemExit("THRESHOLD_MUST_BE_BETWEEN_0_AND_1")

    torch.set_num_threads(2)
    device = torch.device("cpu")
    dataset = StenosisDataset(Path(args.data), "val")
    checkpoint = Path(args.checkpoint)
    if not checkpoint.is_file():
        raise SystemExit(f"CHECKPOINT_NOT_FOUND: {checkpoint}")

    model = UNet().to(device)
    state = torch.load(checkpoint, map_location=device, weights_only=True)
    model.load_state_dict(state)
    model.eval()

    output = Path(args.output)
    output.mkdir(parents=True, exist_ok=True)
    rows = []
    total_tp = total_fp = total_fn = 0

    with torch.no_grad():
        for index in range(len(dataset)):
            image, mask = dataset[index]
            probability = torch.sigmoid(model(image.unsqueeze(0).to(device)))[0, 0]
            prediction = probability > args.threshold
            target = mask[0] > 0.5

            tp = int(torch.logical_and(prediction, target).sum().item())
            fp = int(torch.logical_and(prediction, torch.logical_not(target)).sum().item())
            fn = int(torch.logical_and(torch.logical_not(prediction), target).sum().item())
            pred_pixels = tp + fp
            target_pixels = tp + fn
            dice_denominator = 2 * tp + fp + fn
            dice = (2 * tp / dice_denominator) if dice_denominator else 1.0
            precision = (tp / pred_pixels) if pred_pixels else 0.0
            recall = (tp / target_pixels) if target_pixels else 0.0

            if fn > 1.5 * max(fp, 1):
                category = "missed_target_area"
            elif fp > 1.5 * max(fn, 1):
                category = "extra_predicted_area"
            else:
                category = "mixed_or_boundary_error"

            image_name = dataset.samples[index][0].name
            rows.append({
                "index": index,
                "image": image_name,
                "dice": float(dice),
                "precision": float(precision),
                "recall": float(recall),
                "tp_pixels": tp,
                "fp_pixels": fp,
                "fn_pixels": fn,
                "predicted_pixels": pred_pixels,
                "target_pixels": target_pixels,
                "predicted_to_target_ratio": float(pred_pixels / max(target_pixels, 1)),
                "error_pattern": category,
            })
            total_tp += tp
            total_fp += fp
            total_fn += fn

    if not rows:
        raise SystemExit("EMPTY_VALIDATION_SPLIT")

    rows.sort(key=lambda row: row["dice"])
    counts = Counter(row["error_pattern"] for row in rows)
    summary = {
        "dataset_split": "validation",
        "images_analyzed": len(rows),
        "threshold": args.threshold,
        "mean_per_image_dice": float(np.mean([r["dice"] for r in rows])),
        "median_per_image_dice": float(np.median([r["dice"] for r in rows])),
        "mean_per_image_precision": float(np.mean([r["precision"] for r in rows])),
        "mean_per_image_recall": float(np.mean([r["recall"] for r in rows])),
        "aggregate_pixel_dice": float((2 * total_tp / (2 * total_tp + total_fp + total_fn)) if (2 * total_tp + total_fp + total_fn) else 1.0),
        "error_pattern_counts": dict(counts),
        "low_dice_below_0_20": sum(r["dice"] < 0.20 for r in rows),
        "worst_10_validation_images": rows[:10],
        "best_10_validation_images": list(reversed(rows[-10:])),
        "limitations": [
            "This is a validation-set research diagnostic, not a clinical performance assessment.",
            "Pixel-balance categories are heuristics, not clinical diagnoses.",
            "Image-level metrics cannot identify the cause of an error without expert review of the source image, annotation, and prediction.",
            "The test split is intentionally not used for model selection or error ranking."
        ]
    }

    csv_path = output / "validation_sample_metrics.csv"
    with csv_path.open("w", newline="", encoding="utf-8") as handle:
        writer = csv.DictWriter(handle, fieldnames=list(rows[0].keys()))
        writer.writeheader()
        writer.writerows(rows)

    json_path = output / "validation_error_analysis.json"
    json_path.write_text(json.dumps(summary, indent=2), encoding="utf-8")
    print(f"VALIDATION_IMAGES_ANALYZED={len(rows)}", flush=True)
    print(f"MEAN_VALIDATION_DICE={summary['mean_per_image_dice']:.6f}", flush=True)
    print(f"AGGREGATE_PIXEL_DICE={summary['aggregate_pixel_dice']:.6f}", flush=True)
    print(f"ERROR_PATTERNS={json.dumps(dict(counts), sort_keys=True)}", flush=True)
    for row in rows[:10]:
        print(f"WORST_VALIDATION image={row['image']} dice={row['dice']:.4f} "
              f"FP={row['fp_pixels']} FN={row['fn_pixels']} pattern={row['error_pattern']}", flush=True)
    print("VALIDATION_ERROR_ANALYSIS_COMPLETED", flush=True)


if __name__ == "__main__":
    main()
