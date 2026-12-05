import argparse
import csv
from pathlib import Path

import numpy as np
from PIL import Image, ImageDraw, ImageFont
import torch

from train_stenosis import StenosisDataset, UNet
from download_drive_results import drive_client, download_latest
from upload_drive_results import make_drive_client, upload_file


def overlay(gray, mask, color, alpha=0.48):
    base = np.asarray(gray.convert("RGB"), dtype=np.float32)
    selected = mask.astype(bool)
    tint = np.zeros_like(base)
    tint[:] = color
    base[selected] = base[selected] * (1 - alpha) + tint[selected] * alpha
    return Image.fromarray(np.clip(base, 0, 255).astype(np.uint8))


def compare(gray, target, pred):
    base = np.asarray(gray.convert("RGB"), dtype=np.float32)
    tp = target & pred
    fp = (~target) & pred
    fn = target & (~pred)
    colors = np.zeros_like(base)
    colors[tp] = (40, 220, 80)
    colors[fp] = (255, 55, 55)
    colors[fn] = (40, 130, 255)
    selected = tp | fp | fn
    base[selected] = base[selected] * 0.42 + colors[selected] * 0.58
    return Image.fromarray(np.clip(base, 0, 255).astype(np.uint8))


def make_sheet(dataset, model, rows, out_path, title):
    tile, header_h = 512, 76
    row_h = tile + header_h
    sheet = Image.new("RGB", (tile * 4, row_h * len(rows)), (245, 245, 245))
    draw = ImageDraw.Draw(sheet)
    try:
        font = ImageFont.truetype("DejaVuSans.ttf", 22)
        small = ImageFont.truetype("DejaVuSans.ttf", 16)
    except OSError:
        font = small = ImageFont.load_default()
    headings = ["Original", "Ground truth", "Prediction", "TP green / FP red / FN blue"]
    for row_no, row in enumerate(rows):
        idx = int(row["index"])
        image_path, mask_path = dataset.samples[idx]
        with Image.open(image_path) as im:
            gray = im.convert("L").resize((tile, tile), Image.Resampling.BILINEAR)
        with Image.open(mask_path) as im:
            target_img = im.convert("L").resize((tile, tile), Image.Resampling.NEAREST)
        target = np.asarray(target_img) > 0
        image_tensor, _ = dataset[idx]
        with torch.no_grad():
            prob = torch.sigmoid(model(image_tensor.unsqueeze(0)))[0, 0].cpu().numpy()
        pred = prob > 0.5
        top = row_no * row_h
        draw.text((8, top + 4), f"{title} | {image_path.name} | Dice={float(row['dice']):.3f} | P={float(row['precision']):.3f} | R={float(row['recall']):.3f}", fill=(15, 15, 15), font=font)
        panels = [gray.convert("RGB"), overlay(gray, target, (40,220,80)), overlay(gray, pred, (255,55,55)), compare(gray, target, pred)]
        for col, panel in enumerate(panels):
            x = col * tile
            draw.text((x + 8, top + 42), headings[col], fill=(20,20,20), font=small)
            sheet.paste(panel, (x, top + header_h))
    sheet.save(out_path, optimize=True)
    print(f"DIAGNOSTIC_REPORT_SAVED={out_path}", flush=True)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--data", default="data/stenosis_binary_dataset")
    parser.add_argument("--output", default="outputs")
    args = parser.parse_args()
    out = Path(args.output)
    out.mkdir(parents=True, exist_ok=True)
    csv_path = out / "test_sample_metrics.csv"
    download_latest(drive_client(), "test_sample_metrics.csv", csv_path)
    with csv_path.open(newline="", encoding="utf-8") as f:
        rows = list(csv.DictReader(f))
    if not rows:
        raise SystemExit("EMPTY_METRICS_CSV")
    dataset = StenosisDataset(Path(args.data), "test")
    if len(dataset) != len(rows):
        raise SystemExit(f"DATASET_CSV_COUNT_MISMATCH dataset={len(dataset)} csv={len(rows)}")
    rows_sorted = sorted(rows, key=lambda r: float(r["dice"]))
    worst = rows_sorted[:10]
    best = list(reversed(rows_sorted[-10:]))
    torch.set_num_threads(2)
    model = UNet()
    checkpoint = out / "stenosis_unet_best.pth"
    if not checkpoint.is_file():
        raise SystemExit("SAVED_CHECKPOINT_MISSING")
    model.load_state_dict(torch.load(checkpoint, map_location="cpu"))
    model.eval()
    worst_path = out / "test_worst_cases.png"
    best_path = out / "test_best_cases.png"
    make_sheet(dataset, model, worst, worst_path, "10 WORST TEST CASES")
    make_sheet(dataset, model, best, best_path, "10 BEST TEST CASES")
    drive = make_drive_client()
    upload_file(drive, worst_path)
    upload_file(drive, best_path)
    print("TARGETED_DIAGNOSTIC_REPORTS_UPLOADED", flush=True)


if __name__ == "__main__":
    main()
