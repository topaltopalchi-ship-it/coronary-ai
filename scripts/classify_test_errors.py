import argparse
import csv
import json
from collections import Counter
from pathlib import Path

from download_drive_results import drive_client, download_latest


def classify(row):
    tp = row["intersection_pixels"]
    fp = max(row["predicted_pixels"] - tp, 0)
    fn = max(row["target_pixels"] - tp, 0)
    if fn > 1.5 * max(fp, 1):
        category = "missed_target_area"
        explanation = "False-negative pixels dominate: the prediction misses more of the reference mask."
    elif fp > 1.5 * max(fn, 1):
        category = "extra_predicted_area"
        explanation = "False-positive pixels dominate: the prediction adds more area outside the reference mask."
    else:
        category = "mixed_or_boundary_error"
        explanation = "False-positive and false-negative areas are relatively balanced; inspect alignment and mask boundaries."
    return category, fp, fn, explanation


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--output", default="outputs")
    args = parser.parse_args()
    out = Path(args.output)
    out.mkdir(parents=True, exist_ok=True)
    csv_path = out / "test_sample_metrics.csv"

    drive = drive_client()
    download_latest(drive, "test_sample_metrics.csv", csv_path)

    with csv_path.open(newline="", encoding="utf-8") as f:
        rows = list(csv.DictReader(f))
    if not rows:
        raise SystemExit("EMPTY_METRICS_CSV")

    required = {"image", "dice", "precision", "recall", "target_pixels", "predicted_pixels", "intersection_pixels"}
    missing = required - set(rows[0])
    if missing:
        raise SystemExit("MISSING_CSV_COLUMNS: " + ", ".join(sorted(missing)))

    enriched = []
    for raw in rows:
        r = dict(raw)
        for key in ("dice", "precision", "recall"):
            r[key] = float(r[key])
        for key in ("target_pixels", "predicted_pixels", "intersection_pixels"):
            r[key] = int(r[key])
        category, fp, fn, explanation = classify(r)
        r["false_positive_pixels"] = fp
        r["false_negative_pixels"] = fn
        r["error_category"] = category
        r["interpretation"] = explanation
        r["predicted_target_ratio"] = r["predicted_pixels"] / max(r["target_pixels"], 1)
        enriched.append(r)

    counts = Counter(r["error_category"] for r in enriched)
    poor = [r for r in enriched if r["dice"] < 0.20]
    summary = {
        "images_analyzed": len(enriched),
        "low_dice_threshold": 0.20,
        "low_dice_images": len(poor),
        "error_category_counts": dict(counts),
        "limitations": [
            "Categories are pixel-error balance heuristics, not clinical diagnoses.",
            "Metrics alone cannot determine whether an error is caused by image quality, annotation quality, projection, vessel overlap, or model architecture.",
            "Review the corresponding original image, reference mask, prediction, and overlay before drawing conclusions."
        ],
        "low_dice_cases": [
            {k: r[k] for k in ("image", "dice", "precision", "recall", "predicted_target_ratio",
                                "false_positive_pixels", "false_negative_pixels", "error_category", "interpretation")}
            for r in sorted(poor, key=lambda x: x["dice"])
        ]
    }

    report_csv = out / "test_error_diagnostics.csv"
    fields = list(enriched[0].keys())
    with report_csv.open("w", newline="", encoding="utf-8") as f:
        writer = csv.DictWriter(f, fieldnames=fields)
        writer.writeheader()
        writer.writerows(enriched)

    report_json = out / "test_error_diagnostics.json"
    report_json.write_text(json.dumps(summary, indent=2), encoding="utf-8")

    print("=== ERROR BALANCE DIAGNOSTICS ===", flush=True)
    print(f"IMAGES_ANALYZED={len(enriched)}", flush=True)
    print(f"LOW_DICE_BELOW_0_20={len(poor)}", flush=True)
    for category, count in sorted(counts.items()):
        print(f"CATEGORY_{category.upper()}={count}", flush=True)
    print("=== LOW DICE CASES ===", flush=True)
    for r in summary["low_dice_cases"]:
        print(f"CASE image={r['image']} dice={r['dice']:.4f} category={r['error_category']} "
              f"FP={r['false_positive_pixels']} FN={r['false_negative_pixels']}", flush=True)
    print("DIAGNOSTICS_REPORTS_CREATED", flush=True)


if __name__ == "__main__":
    main()
