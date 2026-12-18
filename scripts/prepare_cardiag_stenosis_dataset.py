#!/usr/bin/env python3
"""Convert CARDIAG case folders into the binary Stenoz training-manifest format.

Expected CARDIAG case layout:
  <case>/img.png
  <case>/binary.png
  <case>/uncertainty.png   (optional; non-zero pixels are excluded from loss)
  <case>/metadata.json     (must contain center_id)

The current Stenoz trainer calls its grouping column patient_id. For CARDIAG,
this converter stores a pseudonymous center-level group key there, so train,
validation and test are separated by acquisition center. This is deliberately
more conservative than assuming each image folder is a unique patient.
"""
from __future__ import annotations

import argparse
import csv
import hashlib
import json
import shutil
from pathlib import Path

import numpy as np
from PIL import Image


def read_gray(path: Path) -> np.ndarray:
    with Image.open(path) as image:
        image.load()
        return np.asarray(image.convert("L"), dtype=np.uint8)


def center_group(center_id: object) -> str:
    digest = hashlib.sha256(str(center_id).encode("utf-8")).hexdigest()[:12]
    return f"center_{digest}"


def convert(data_root: Path, output_root: Path) -> tuple[list[dict], dict]:
    data_root = data_root.resolve()
    output_root = output_root.resolve()
    images_out = output_root / "images"
    masks_out = output_root / "masks"
    valid_out = output_root / "valid_masks"
    for folder in (images_out, masks_out, valid_out):
        folder.mkdir(parents=True, exist_ok=True)

    rows: list[dict] = []
    skipped: list[dict] = []
    for case_dir in sorted(p for p in data_root.iterdir() if p.is_dir()):
        image_path = case_dir / "img.png"
        mask_path = case_dir / "binary.png"
        metadata_path = case_dir / "metadata.json"
        if not image_path.is_file():
            continue
        if not mask_path.is_file():
            skipped.append({"case": case_dir.name, "reason": "missing binary.png"})
            continue
        if not metadata_path.is_file():
            skipped.append({"case": case_dir.name, "reason": "missing metadata.json"})
            continue

        metadata = json.loads(metadata_path.read_text(encoding="utf-8"))
        if metadata.get("center_id") is None:
            skipped.append({"case": case_dir.name, "reason": "metadata has no center_id"})
            continue

        image = read_gray(image_path)
        mask = read_gray(mask_path)
        if image.shape != mask.shape:
            skipped.append({"case": case_dir.name, "reason": "image/binary mask dimensions differ"})
            continue
        target = (mask > 0).astype(np.uint8) * 255
        if int(target.sum()) == 0:
            skipped.append({"case": case_dir.name, "reason": "empty binary stenosis mask"})
            continue

        uncertainty_path = case_dir / "uncertainty.png"
        if uncertainty_path.is_file():
            uncertainty = read_gray(uncertainty_path)
            if uncertainty.shape != image.shape:
                skipped.append({"case": case_dir.name, "reason": "uncertainty mask dimensions differ"})
                continue
            valid = (uncertainty == 0).astype(np.uint8) * 255
        else:
            valid = np.full(image.shape, 255, dtype=np.uint8)

        # Exclude cases where expert uncertainty leaves too few supervised pixels.
        if float((valid > 0).mean()) < 0.10:
            skipped.append({"case": case_dir.name, "reason": "less than 10% certain pixels"})
            continue

        safe_id = hashlib.sha256(case_dir.name.encode("utf-8")).hexdigest()[:16]
        image_name = f"{safe_id}.png"
        mask_name = f"{safe_id}.png"
        Image.fromarray(image).save(images_out / image_name)
        Image.fromarray(target).save(masks_out / mask_name)
        Image.fromarray(valid).save(valid_out / mask_name)

        rows.append({
            "task": "stenosis",
            "image_path": f"images/{image_name}",
            "mask_path": f"masks/{mask_name}",
            "patient_id": center_group(metadata["center_id"]),
            "confidence": "1.0",
            "valid_mask_path": f"valid_masks/{mask_name}",
        })

    if not rows:
        raise RuntimeError("No usable CARDIAG image/binary-mask pairs were found.")
    groups = sorted({row["patient_id"] for row in rows})
    if len(groups) < 5:
        raise RuntimeError(
            f"Need all 5 acquisition-center groups for center-separated train/val/test; found {len(groups)}."
        )

    manifest = output_root / "stenosis_manifest.csv"
    with manifest.open("w", newline="", encoding="utf-8") as handle:
        writer = csv.DictWriter(handle, fieldnames=[
            "task", "image_path", "mask_path", "patient_id", "confidence", "valid_mask_path"
        ])
        writer.writeheader()
        writer.writerows(rows)

    report = {
        "usable_cases": len(rows),
        "center_groups": len(groups),
        "skipped_cases": len(skipped),
        "manifest": str(manifest),
        "grouping": "pseudonymous acquisition-center IDs; split groups, not individual patient identifiers",
        "uncertainty_handling": "pixels marked non-zero in uncertainty.png are excluded from training loss and Dice evaluation",
        "skipped_examples": skipped[:20],
        "warning": "This prepares data only. It does not download CARDIAG, train a model, or establish clinical validity."
    }
    (output_root / "cardiag_conversion_report.json").write_text(
        json.dumps(report, indent=2), encoding="utf-8"
    )
    return rows, report


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--data-root", required=True, help="Extracted CARDIAG folder containing case subfolders")
    parser.add_argument("--output-root", required=True, help="Destination for normalized images, masks and manifest")
    args = parser.parse_args()
    _, report = convert(Path(args.data_root), Path(args.output_root))
    print(json.dumps(report, indent=2))


if __name__ == "__main__":
    main()
