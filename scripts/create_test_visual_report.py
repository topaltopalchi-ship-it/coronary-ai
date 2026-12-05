import argparse
import csv
from pathlib import Path

import numpy as np
from PIL import Image, ImageDraw, ImageFont
import torch

from train_stenosis import StenosisDataset, UNet


def blend_mask(gray_image, mask, color, alpha=0.48):
    base = np.asarray(gray_image.convert("RGB"), dtype=np.float32)
    overlay = np.zeros_like(base)
    overlay[..., 0] = color[0]
    overlay[..., 1] = color[1]
    overlay[..., 2] = color[2]
    selected = mask.astype(bool)
    base[selected] = base[selected] * (1.0 - alpha) + overlay[selected] * alpha
    return Image.fromarray(np.clip(base, 0, 255).astype(np.uint8))


def comparison_image(gray_image, target, prediction):
    base = np.asarray(gray_image.convert("RGB"), dtype=np.float32)
    target = target.astype(bool)
    prediction = prediction.astype(bool)
    tp = target & prediction
    fp = (~target) & prediction
    fn = target & (~prediction)
    colors = np.zeros_like(base)
    colors[tp] = (40, 220, 80)    # correctly predicted foreground
    colors[fp] = (255, 55, 55)    # false positive
    colors[fn] = (40, 130, 255)   # false negative
    selected = tp | fp | fn
    base[selected] = base[selected] * 0.42 + colors[selected] * 0.58
    return Image.fromarray(np.clip(base, 0, 255).astype(np.uint8))


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--data", default="data/stenosis_binary_dataset")
    parser.add_argument("--checkpoint", default="outputs/stenosis_unet_best.pth")
    parser.add_argument("--output", default="outputs")
    parser.add_argument("--samples", type=int, default=12)
    args = parser.parse_args()

    torch.set_num_threads(2)
    device = torch.device("cpu")
    output_dir = Path(args.output)
    output_dir.mkdir(parents=True, exist_ok=True)

    test_ds = StenosisDataset(Path(args.data), "test")
    model = UNet().to(device)
    state = torch.load(args.checkpoint, map_location=device)
    model.load_state_dict(state)
    model.eval()

    rows = []
    predictions_by_index = {}
    with torch.no_grad():
        for index, (image_tensor, mask_tensor) in enumerate(test_ds):
            logits = model(image_tensor.unsqueeze(0).to(device))
            probability = torch.sigmoid(logits)[0, 0].cpu().numpy()
            prediction = probability > 0.5
            target = mask_tensor[0].numpy() > 0.5

            intersection = int(np.logical_and(prediction, target).sum())
            pred_pixels = int(prediction.sum())
            target_pixels = int(target.sum())
            dice = (2.0 * intersection + 1e-6) / (pred_pixels + target_pixels + 1e-6)
            precision = intersection / pred_pixels if pred_pixels else 0.0
            recall = intersection / target_pixels if target_pixels else 0.0
            image_path, mask_path = test_ds.samples[index]
            rows.append({
                "index": index,
                "image": image_path.name,
                "mask": mask_path.name,
                "dice": f"{dice:.6f}",
                "precision": f"{precision:.6f}",
                "recall": f"{recall:.6f}",
                "target_pixels": target_pixels,
                "predicted_pixels": pred_pixels,
                "intersection_pixels": intersection,
            })
            if len(predictions_by_index) < args.samples:
                predictions_by_index[index] = prediction

    csv_path = output_dir / "test_sample_metrics.csv"
    with csv_path.open("w", newline="", encoding="utf-8") as handle:
        writer = csv.DictWriter(handle, fieldnames=list(rows[0].keys()))
        writer.writeheader()
        writer.writerows(rows)

    selected = np.linspace(0, len(test_ds) - 1, num=min(args.samples, len(test_ds)), dtype=int)
    tile = 512
    header_h = 64
    row_h = tile + header_h
    sheet = Image.new("RGB", (tile * 4, row_h * len(selected)), (245, 245, 245))
    draw = ImageDraw.Draw(sheet)
    try:
        font = ImageFont.truetype("DejaVuSans.ttf", 22)
        small_font = ImageFont.truetype("DejaVuSans.ttf", 16)
    except OSError:
        font = ImageFont.load_default()
        small_font = ImageFont.load_default()

    headings = ["Original angiogram", "Ground truth mask (green)", "Model prediction (red)", "Overlay: TP green / FP red / FN blue"]
    for row_number, index in enumerate(selected):
        image_path, mask_path = test_ds.samples[int(index)]
        with Image.open(image_path) as source:
            gray = source.convert("L").resize((tile, tile), Image.Resampling.BILINEAR)
        with Image.open(mask_path) as source:
            target_img = source.convert("L").resize((tile, tile), Image.Resampling.NEAREST)
        target = np.asarray(target_img) > 0
        if int(index) not in predictions_by_index:
            image_tensor, _ = test_ds[int(index)]
            with torch.no_grad():
                logits = model(image_tensor.unsqueeze(0).to(device))
                prediction = torch.sigmoid(logits)[0, 0].cpu().numpy() > 0.5
        else:
            prediction = predictions_by_index[int(index)]

        row = rows[int(index)]
        top = row_number * row_h
        draw.text((8, top + 5), f"{image_path.name} | per-image Dice={float(row['dice']):.3f}", fill=(20, 20, 20), font=font)
        panels = [
            gray.convert("RGB"),
            blend_mask(gray, target, (40, 220, 80)),
            blend_mask(gray, prediction, (255, 55, 55)),
            comparison_image(gray, target, prediction),
        ]
        for col, (heading, panel) in enumerate(zip(headings, panels)):
            x = col * tile
            draw.text((x + 8, top + 38), heading, fill=(20, 20, 20), font=small_font)
            sheet.paste(panel, (x, top + header_h))

    report_path = output_dir / "test_visual_report.png"
    sheet.save(report_path, optimize=True)
    mean_dice = float(np.mean([float(row["dice"]) for row in rows]))
    print(f"TEST_IMAGES_EVALUATED={len(rows)}", flush=True)
    print(f"TEST_MEAN_PER_IMAGE_DICE={mean_dice:.6f}", flush=True)
    print(f"VISUAL_REPORT_SAVED={report_path}", flush=True)
    print(f"PER_IMAGE_METRICS_SAVED={csv_path}", flush=True)


if __name__ == "__main__":
    main()
