#!/usr/bin/env python3
"""Create a tiny, clearly synthetic dataset to smoke-test the data pipeline.

These geometric drawings are NOT angiograms and must never be used to train,
evaluate, demonstrate clinical performance, or make medical decisions.
"""
import argparse
import csv
from pathlib import Path

import numpy as np
from PIL import Image, ImageDraw, ImageFilter


def draw_case(seed: int, width: int, height: int):
    rng = np.random.default_rng(seed)
    image = Image.new("RGB", (width, height), (8, 12, 22))
    mask = Image.new("L", (width, height), 0)
    draw_image = ImageDraw.Draw(image)
    draw_mask = ImageDraw.Draw(mask)

    # A deliberately simple abstract curved tube, not anatomical imagery.
    x0 = int(width * 0.18)
    x1 = int(width * 0.82)
    y_mid = int(height * rng.uniform(0.38, 0.62))
    amplitude = int(height * rng.uniform(0.08, 0.18))
    points = []
    for x in range(x0, x1 + 1, 3):
        t = (x - x0) / max(1, x1 - x0)
        y = int(y_mid + amplitude * np.sin(t * np.pi * 1.5 + seed * 0.17))
        points.append((x, y))

    radius = max(4, width // 70)
    # Draw a soft bright guide line on a dark background.
    draw_image.line(points, fill=(95, 105, 118), width=radius * 4)
    draw_image.line(points, fill=(205, 215, 225), width=radius * 2)
    draw_mask.line(points, fill=1, width=radius * 2)

    # Synthetic lesion-region label: a small marked segment only.
    lesion_center = int(len(points) * rng.uniform(0.42, 0.65))
    lesion_points = points[max(0, lesion_center - 3):lesion_center + 4]
    if len(lesion_points) > 1:
        draw_mask.line(lesion_points, fill=2, width=radius * 2 + 2)
        draw_image.line(lesion_points, fill=(245, 180, 95), width=max(2, radius))

    # Add low-amplitude background texture, without changing the mask.
    pixels = np.asarray(image).astype(np.int16)
    noise = rng.normal(0, 2.0, pixels.shape[:2] + (1,))
    pixels = np.clip(pixels + noise, 0, 255).astype(np.uint8)
    image = Image.fromarray(pixels, "RGB").filter(ImageFilter.GaussianBlur(0.25))
    return image, mask


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output-dir", required=True, type=Path)
    parser.add_argument("--patients-per-split", type=int, default=2)
    parser.add_argument("--frames-per-patient", type=int, default=2)
    parser.add_argument("--width", type=int, default=256)
    parser.add_argument("--height", type=int, default=256)
    parser.add_argument("--seed", type=int, default=2026)
    args = parser.parse_args()

    if args.patients_per_split < 1 or args.frames_per_patient < 1:
        parser.error("patient and frame counts must be at least 1")
    if args.width < 64 or args.height < 64:
        parser.error("image width and height must each be at least 64")

    root = args.output_dir.resolve()
    image_dir = root / "frames"
    mask_dir = root / "masks"
    image_dir.mkdir(parents=True, exist_ok=True)
    mask_dir.mkdir(parents=True, exist_ok=True)
    manifest_path = root / "coronary_manifest.csv"
    review_path = root / "mask-review.csv"

    manifest_rows = []
    review_rows = []
    rng = np.random.default_rng(args.seed)
    for split in ("train", "val", "test"):
        for patient_index in range(args.patients_per_split):
            patient_id = f"SYNTH_{split.upper()}_{patient_index + 1:03d}"
            for frame_index in range(args.frames_per_patient):
                stem = f"{patient_id}_frame_{frame_index + 1:03d}"
                image_rel = Path("frames") / f"{stem}.png"
                mask_rel = Path("masks") / f"{stem}.png"
                image, mask = draw_case(
                    int(rng.integers(0, 2**31 - 1)), args.width, args.height
                )
                image.save(root / image_rel, format="PNG")
                mask.save(root / mask_rel, format="PNG")
                manifest_rows.append({
                    "split": split, "patient_id": patient_id,
                    "image_path": image_rel.as_posix(),
                    "mask_path": mask_rel.as_posix()
                })
                review_rows.append({
                    "image_path": image_rel.as_posix(),
                    "mask_path": mask_rel.as_posix(),
                    "patient_id": patient_id, "split": split,
                    "decision": "accepted"
                })

    with manifest_path.open("w", newline="", encoding="utf-8") as handle:
        writer = csv.DictWriter(handle, fieldnames=[
            "split", "patient_id", "image_path", "mask_path"
        ])
        writer.writeheader()
        writer.writerows(manifest_rows)

    with review_path.open("w", newline="", encoding="utf-8") as handle:
        writer = csv.DictWriter(handle, fieldnames=[
            "image_path", "mask_path", "patient_id", "split", "decision"
        ])
        writer.writeheader()
        writer.writerows(review_rows)

    print("SYNTHETIC DEMO ONLY — NOT REAL ANGIOGRAPHY DATA")
    print(f"Images: {len(manifest_rows)}")
    print(f"Manifest: {manifest_path}")
    print(f"Review log: {review_path}")
    print("All demo decisions are pre-marked accepted only to test software wiring.")
    print("Do not use these samples for model quality claims or clinical evaluation.")


if __name__ == "__main__":
    main()
