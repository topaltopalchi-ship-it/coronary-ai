import argparse
import csv
from pathlib import Path
import numpy as np

from download_drive_results import drive_client, download_latest


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--output", default="outputs")
    args = parser.parse_args()
    output = Path(args.output)
    output.mkdir(parents=True, exist_ok=True)
    csv_path = output / "test_sample_metrics.csv"

    drive = drive_client()
    download_latest(drive, "test_sample_metrics.csv", csv_path)

    with csv_path.open(newline="", encoding="utf-8") as handle:
        rows = list(csv.DictReader(handle))
    if not rows:
        raise SystemExit("EMPTY_METRICS_CSV")

    for row in rows:
        for key in ("dice", "precision", "recall"):
            row[key] = float(row[key])
        for key in ("target_pixels", "predicted_pixels", "intersection_pixels"):
            row[key] = int(row[key])

    dice = np.array([r["dice"] for r in rows], dtype=float)
    precision = np.array([r["precision"] for r in rows], dtype=float)
    recall = np.array([r["recall"] for r in rows], dtype=float)
    ratios = np.array([
        r["predicted_pixels"] / max(r["target_pixels"], 1) for r in rows
    ], dtype=float)

    print("=== TEST SET SUMMARY ===", flush=True)
    print(f"IMAGES={len(rows)}", flush=True)
    print(f"MEAN_DICE={dice.mean():.6f}", flush=True)
    print(f"MEDIAN_DICE={np.median(dice):.6f}", flush=True)
    print(f"STD_DICE={dice.std():.6f}", flush=True)
    print(f"MEAN_PRECISION={precision.mean():.6f}", flush=True)
    print(f"MEAN_RECALL={recall.mean():.6f}", flush=True)
    print(f"MEDIAN_PREDICTED_TO_TARGET_PIXEL_RATIO={np.median(ratios):.4f}", flush=True)
    print(f"DICE_BELOW_0_20={int((dice < 0.20).sum())}", flush=True)
    print(f"DICE_0_20_TO_0_50={int(((dice >= 0.20) & (dice < 0.50)).sum())}", flush=True)
    print(f"DICE_AT_LEAST_0_50={int((dice >= 0.50).sum())}", flush=True)
    print(f"ZERO_PREDICTION_IMAGES={sum(r['predicted_pixels'] == 0 for r in rows)}", flush=True)

    print("=== 10 WORST IMAGES ===", flush=True)
    for r in sorted(rows, key=lambda x: x["dice"])[:10]:
        print(
            f"WORST image={r['image']} dice={r['dice']:.4f} "
            f"precision={r['precision']:.4f} recall={r['recall']:.4f} "
            f"pred/target={r['predicted_pixels']/max(r['target_pixels'],1):.3f}",
            flush=True,
        )

    print("=== 10 BEST IMAGES ===", flush=True)
    for r in sorted(rows, key=lambda x: x["dice"], reverse=True)[:10]:
        print(
            f"BEST image={r['image']} dice={r['dice']:.4f} "
            f"precision={r['precision']:.4f} recall={r['recall']:.4f} "
            f"pred/target={r['predicted_pixels']/max(r['target_pixels'],1):.3f}",
            flush=True,
        )
    print("METRICS_ANALYSIS_COMPLETED", flush=True)


if __name__ == "__main__":
    main()
