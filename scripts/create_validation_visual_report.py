import argparse
import csv
import json
from pathlib import Path

import numpy as np
from PIL import Image, ImageDraw, ImageFont
import torch

from train_stenosis import StenosisDataset, UNet
from upload_drive_results import RESULTS_FOLDER_ID, make_drive_client, upload_file


def overlay(gray, mask, color, alpha=0.48):
    base = np.asarray(gray.convert("RGB"), dtype=np.float32)
    selected = mask.astype(bool)
    tint = np.zeros_like(base)
    tint[:] = color
    base[selected] = base[selected] * (1.0 - alpha) + tint[selected] * alpha
    return Image.fromarray(np.clip(base, 0, 255).astype(np.uint8))


def comparison(gray, target, prediction):
    base = np.asarray(gray.convert("RGB"), dtype=np.float32)
    target = target.astype(bool)
    prediction = prediction.astype(bool)
    tp = target & prediction
    fp = (~target) & prediction
    fn = target & (~prediction)
    colors = np.zeros_like(base)
    colors[tp] = (40, 220, 80)
    colors[fp] = (255, 55, 55)
    colors[fn] = (40, 130, 255)
    selected = tp | fp | fn
    base[selected] = base[selected] * 0.42 + colors[selected] * 0.58
    return Image.fromarray(np.clip(base, 0, 255).astype(np.uint8))


def main():
    parser = argparse.ArgumentParser(description="Create a validation-only visual error report.")
    parser.add_argument("--data", default="data/stenosis_binary_dataset")
    parser.add_argument("--checkpoint", default="outputs/stenosis_unet_best.pth")
    parser.add_argument("--metrics", default="outputs/validation_error_analysis/validation_sample_metrics.csv")
    parser.add_argument("--output", default="outputs/validation_error_analysis")
    parser.add_argument("--samples", type=int, default=10)
    args = parser.parse_args()
    if not 1 <= args.samples <= 20:
        raise SystemExit("SAMPLES_MUST_BE_BETWEEN_1_AND_20")

    output = Path(args.output)
    output.mkdir(parents=True, exist_ok=True)
    metrics_path = Path(args.metrics)
    checkpoint_path = Path(args.checkpoint)
    if not metrics_path.is_file() or not checkpoint_path.is_file():
        raise SystemExit("VALIDATION_METRICS_OR_CHECKPOINT_MISSING")

    with metrics_path.open(newline="", encoding="utf-8") as handle:
        metric_rows = list(csv.DictReader(handle))
    if not metric_rows:
        raise SystemExit("EMPTY_VALIDATION_METRICS")

    dataset = StenosisDataset(Path(args.data), "val")
    if len(dataset) != len(metric_rows):
        raise SystemExit(f"DATASET_METRICS_COUNT_MISMATCH dataset={len(dataset)} metrics={len(metric_rows)}")

    worst = sorted(metric_rows, key=lambda row: float(row["dice"]))[:min(args.samples, len(metric_rows))]
    torch.set_num_threads(2)
    device = torch.device("cpu")
    model = UNet().to(device)
    model.load_state_dict(torch.load(checkpoint_path, map_location=device, weights_only=True))
    model.eval()

    tile = 512
    header_h = 78
    row_h = tile + header_h
    sheet = Image.new("RGB", (tile * 4, row_h * len(worst)), (245, 245, 245))
    draw = ImageDraw.Draw(sheet)
    try:
        title_font = ImageFont.truetype("DejaVuSans.ttf", 20)
        label_font = ImageFont.truetype("DejaVuSans.ttf", 16)
    except OSError:
        title_font = label_font = ImageFont.load_default()

    headings = [
        "Original angiogram",
        "Ground truth (green)",
        "Model prediction (red)",
        "TP green / FP red / FN blue",
    ]
    selected_summary = []
    with torch.no_grad():
        for row_number, row in enumerate(worst):
            index = int(row["index"])
            image_tensor, mask_tensor = dataset[index]
            image = np.clip(image_tensor[0].numpy() * 255.0, 0, 255).astype(np.uint8)
            target = mask_tensor[0].numpy() > 0.5
            probability = torch.sigmoid(model(image_tensor.unsqueeze(0).to(device)))[0, 0].cpu().numpy()
            prediction = probability > 0.5
            gray = Image.fromarray(image, mode="L")
            top = row_number * row_h
            name = dataset.samples[index][0].name
            title = (
                f"{name} | Dice={float(row['dice']):.3f} | "
                f"Precision={float(row['precision']):.3f} | Recall={float(row['recall']):.3f}"
            )
            draw.text((8, top + 5), title, fill=(15, 15, 15), font=title_font)
            panels = [
                gray.convert("RGB"),
                overlay(gray, target, (40, 220, 80)),
                overlay(gray, prediction, (255, 55, 55)),
                comparison(gray, target, prediction),
            ]
            for column, panel in enumerate(panels):
                x = column * tile
                draw.text((x + 8, top + 43), headings[column], fill=(20, 20, 20), font=label_font)
                sheet.paste(panel, (x, top + header_h))
            selected_summary.append({
                "index": index,
                "image": name,
                "dice": float(row["dice"]),
                "precision": float(row["precision"]),
                "recall": float(row["recall"]),
                "error_pattern": row["error_pattern"],
            })

    image_path = output / "validation_worst_cases.png"
    sheet.save(image_path, optimize=True)
    summary_path = output / "validation_visual_cases.json"
    summary_path.write_text(json.dumps({
        "dataset_split": "validation",
        "threshold": 0.5,
        "samples_visualized": len(selected_summary),
        "panels": {
            "ground_truth": "green overlay",
            "prediction": "red overlay",
            "comparison": "green=true positive, red=false positive, blue=false negative",
        },
        "cases": selected_summary,
        "limitations": [
            "Research diagnostic only; not a clinical performance assessment.",
            "Visual error patterns require expert review of the source angiogram and annotation.",
            "The test split was not accessed by this report."
        ],
    }, indent=2), encoding="utf-8")

    drive = make_drive_client()
    upload_file(drive, image_path, "validation_worst_cases.png")
    upload_file(drive, summary_path, "validation_visual_cases.json")
    for name in ("validation_worst_cases.png", "validation_visual_cases.json"):
        response = drive.files().list(
            q=f"'{RESULTS_FOLDER_ID}' in parents and name='{name}' and trashed=false",
            orderBy="modifiedTime desc",
            pageSize=1,
            fields="files(id,name,webViewLink,size)",
            supportsAllDrives=True,
            includeItemsFromAllDrives=True,
        ).execute()
        files = response.get("files", [])
        if files:
            item = files[0]
            print(f"DRIVE_REPORT_LINK name={name} url={item.get('webViewLink', '')} size={item.get('size', '')}", flush=True)

    print(f"VALIDATION_VISUAL_REPORT_COMPLETED samples={len(selected_summary)}", flush=True)


if __name__ == "__main__":
    main()
