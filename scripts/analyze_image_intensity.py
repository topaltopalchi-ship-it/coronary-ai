import argparse
import csv
import json
from pathlib import Path

import numpy as np
from PIL import Image

SPLITS = ("train", "val", "test")
SIZE = (512, 512)
PERCENTILES = (1, 5, 25, 50, 75, 95, 99)


def analyze_image(path):
    with Image.open(path) as source:
        image = source.convert("L").resize(SIZE, Image.Resampling.BILINEAR)
    pixels = np.asarray(image, dtype=np.float32) / 255.0
    result = {
        "image": path.name,
        "mean": float(pixels.mean()),
        "std": float(pixels.std()),
        "min": float(pixels.min()),
        "max": float(pixels.max()),
        "fraction_below_0_02": float((pixels < 0.02).mean()),
        "fraction_above_0_98": float((pixels > 0.98).mean()),
    }
    for p, value in zip(PERCENTILES, np.percentile(pixels, PERCENTILES)):
        result[f"p{p}"] = float(value)
    hist, _ = np.histogram(pixels, bins=32, range=(0.0, 1.0))
    result["_histogram"] = (hist / max(hist.sum(), 1)).tolist()
    return result


def main():
    parser = argparse.ArgumentParser(description="Measure grayscale intensity variation without changing source images.")
    parser.add_argument("--data", default="data/stenosis_binary_dataset")
    parser.add_argument("--output", default="outputs")
    args = parser.parse_args()

    root = Path(args.data)
    output = Path(args.output)
    output.mkdir(parents=True, exist_ok=True)
    all_rows = []
    summaries = {}
    histogram_summaries = {}

    for split in SPLITS:
        image_dir = root / split / "images"
        paths = sorted(image_dir.glob("*.png"))
        if not paths:
            raise SystemExit(f"NO_PNG_IMAGES_FOUND: {image_dir}")
        rows = [analyze_image(path) for path in paths]
        all_rows.extend({"split": split, **{k: v for k, v in row.items() if k != "_histogram"}} for row in rows)

        metrics = ("mean", "std", "min", "max", "p1", "p5", "p25", "p50", "p75", "p95", "p99",
                   "fraction_below_0_02", "fraction_above_0_98")
        summaries[split] = {
            "image_count": len(rows),
            "metrics_across_images": {
                metric: {
                    "mean": float(np.mean([r[metric] for r in rows])),
                    "median": float(np.median([r[metric] for r in rows])),
                    "std": float(np.std([r[metric] for r in rows])),
                    "min": float(np.min([r[metric] for r in rows])),
                    "max": float(np.max([r[metric] for r in rows])),
                } for metric in metrics
            },
        }
        histogram_summaries[split] = np.mean([r["_histogram"] for r in rows], axis=0).tolist()

    csv_path = output / "image_intensity_report.csv"
    fields = list(all_rows[0].keys())
    with csv_path.open("w", newline="", encoding="utf-8") as handle:
        writer = csv.DictWriter(handle, fieldnames=fields)
        writer.writeheader()
        writer.writerows(all_rows)

    report = {
        "purpose": "Descriptive analysis of grayscale pixel-intensity variation; source images are not modified.",
        "preprocessing_for_measurement": "PIL grayscale conversion, resize to 512x512 with bilinear interpolation, divide uint8 values by 255, matching current training input preparation.",
        "image_count_by_split": {split: summaries[split]["image_count"] for split in SPLITS},
        "summary_by_split": summaries,
        "mean_normalized_histogram_32_bins": histogram_summaries,
        "histogram_bin_edges": np.linspace(0.0, 1.0, 33).tolist(),
        "cautions": [
            "This report measures display pixel intensities, not physical X-ray attenuation or contrast-agent concentration.",
            "Intensity statistics alone cannot establish image quality or prove the cause of low Dice.",
            "The current training pipeline already converts grayscale uint8 pixels to [0,1] by dividing by 255; that does not equalize distributions between images.",
            "No images or masks are modified by this report."
        ]
    }
    json_path = output / "image_intensity_report.json"
    json_path.write_text(json.dumps(report, indent=2), encoding="utf-8")

    print("=== IMAGE INTENSITY REPORT ===", flush=True)
    for split in SPLITS:
        s = summaries[split]
        m = s["metrics_across_images"]
        print(f"{split.upper()} images={s['image_count']} mean_intensity_across_images={m['mean']['mean']:.4f} "
              f"range_of_image_means=[{m['mean']['min']:.4f},{m['mean']['max']:.4f}] "
              f"mean_image_std={m['std']['mean']:.4f}", flush=True)
        print(f"{split.upper()} median_pixel_p1={m['p1']['median']:.4f} "
              f"median_pixel_p50={m['p50']['median']:.4f} median_pixel_p99={m['p99']['median']:.4f}", flush=True)
    print("INTENSITY_REPORT_CREATED", flush=True)


if __name__ == "__main__":
    main()
