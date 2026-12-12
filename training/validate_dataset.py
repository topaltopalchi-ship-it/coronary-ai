#!/usr/bin/env python3
"""Validate a coronary segmentation dataset before model training.

Expected CSV columns: split,patient_id,image_path,mask_path
Mask values: 0=background, 1=vessel lumen, 2=lesion region.
This performs structural checks only; it does not assess annotation correctness.
"""
import argparse
import csv
import json
from collections import Counter, defaultdict
from pathlib import Path

import numpy as np
from PIL import Image

SPLITS = {"train", "val", "test"}
LABELS = {0: "background", 1: "vessel_lumen", 2: "lesion_region"}
IMAGE_EXTENSIONS = {".png", ".jpg", ".jpeg", ".bmp", ".tif", ".tiff"}


def validate(manifest: Path):
    root = manifest.resolve().parent
    issues = []
    warnings = []
    records = []
    metadata_path = root / "dataset_metadata.json"
    if metadata_path.is_file():
        try:
            metadata = json.loads(metadata_path.read_text(encoding="utf-8"))
            semantics = metadata.get("annotationSemantics", {})
            if semantics.get("lesionOnly") and semantics.get("vesselMaskAvailable") is False:
                issues.append(
                    "dataset metadata declares lesion-only annotations with no vessel mask; "
                    "this dataset is not a complete vessel-plus-lesion training target"
                )
        except (OSError, json.JSONDecodeError) as exc:
            issues.append(f"cannot read dataset metadata: {exc}")

    with manifest.open("r", newline="", encoding="utf-8-sig") as handle:
        reader = csv.DictReader(handle)
        required = {"split", "patient_id", "image_path", "mask_path"}
        if not reader.fieldnames or not required.issubset(reader.fieldnames):
            raise ValueError(f"CSV must contain columns: {sorted(required)}")
        for line, row in enumerate(reader, start=2):
            split = (row.get("split") or "").strip().lower()
            patient = (row.get("patient_id") or "").strip()
            image_rel = (row.get("image_path") or "").strip()
            mask_rel = (row.get("mask_path") or "").strip()
            if split not in SPLITS:
                issues.append(f"line {line}: invalid split '{split}'")
                continue
            if not patient:
                issues.append(f"line {line}: missing patient_id")
                continue
            if not image_rel or not mask_rel:
                issues.append(f"line {line}: missing image_path or mask_path")
                continue
            image = (root / image_rel).resolve()
            mask = (root / mask_rel).resolve()
            if not image.is_relative_to(root) or not mask.is_relative_to(root):
                issues.append(f"line {line}: paths must stay inside dataset directory")
                continue
            if not image.is_file() or not mask.is_file():
                issues.append(f"line {line}: image or mask file does not exist")
                continue
            if image.suffix.lower() not in IMAGE_EXTENSIONS:
                issues.append(f"line {line}: unsupported image extension: {image.suffix}")
                continue
            try:
                with Image.open(image) as im:
                    image_size = im.size
                    image_mode = im.mode
                    im.verify()
                with Image.open(mask) as mm:
                    mask_size = mm.size
                    mask_mode = mm.mode
                    if mask_mode != "L":
                        raise ValueError(f"mask mode must be L, got {mask_mode}")
                    mask_array = np.asarray(mm).copy()
            except Exception as exc:
                issues.append(f"line {line}: cannot read image/mask: {exc}")
                continue
            if image_size != mask_size:
                issues.append(
                    f"line {line}: image/mask dimensions differ: {image_size} vs {mask_size}"
                )
                continue
            values = set(np.unique(mask_array).tolist())
            if not values.issubset(set(LABELS)):
                issues.append(f"line {line}: invalid mask labels {sorted(values)}")
                continue
            counts = {LABELS[k]: int(np.count_nonzero(mask_array == k)) for k in LABELS}
            if counts["vessel_lumen"] == 0:
                warnings.append(f"line {line}: no vessel_lumen pixels in mask")
            if counts["lesion_region"] == 0:
                warnings.append(f"line {line}: no lesion_region pixels in mask")
            records.append({
                "line": line, "split": split, "patient_id": patient,
                "image": str(image), "mask": str(mask),
                "width": image_size[0], "height": image_size[1],
                "image_mode": image_mode, "pixel_counts": counts
            })

    split_patients = {
        split: {r["patient_id"] for r in records if r["split"] == split}
        for split in SPLITS
    }
    for split in SPLITS:
        if not any(r["split"] == split for r in records):
            issues.append(f"split '{split}' has no valid records")
    image_level_rows = [r for r in records if r["patient_id"].startswith("ARCADE_IMAGE_LEVEL_")]
    if image_level_rows and len(image_level_rows) != len(records):
        issues.append("manifest mixes image-level ARCADE grouping keys with patient IDs")
    image_level_split = bool(records) and len(image_level_rows) == len(records)
    if image_level_split:
        for row in records:
            expected_prefix = f"ARCADE_IMAGE_LEVEL_{row['split']}_"
            if not row["patient_id"].startswith(expected_prefix):
                issues.append(f"line {row['line']}: image-level grouping key does not match split")
        warnings.append(
            "patient-level leakage cannot be audited: public ARCADE data has no patient/sequence IDs"
        )
    else:
        for left, right in (("train", "val"), ("train", "test"), ("val", "test")):
            overlap = split_patients[left] & split_patients[right]
            if overlap:
                issues.append(
                    f"patient leakage between {left} and {right}: {sorted(overlap)[:10]}"
                )

    image_paths = [r["image"] for r in records]
    mask_paths = [r["mask"] for r in records]
    if len(image_paths) != len(set(image_paths)):
        issues.append("duplicate image paths found")
    if len(mask_paths) != len(set(mask_paths)):
        issues.append("duplicate mask paths found")

    summary = {}
    for split in sorted(SPLITS):
        subset = [r for r in records if r["split"] == split]
        total_pixels = Counter()
        for row in subset:
            total_pixels.update(row["pixel_counts"])
        if total_pixels["vessel_lumen"] == 0:
            issues.append(
                f"split '{split}' contains no vessel_lumen pixels; "
                "the three-class dataset is incomplete and training must be blocked"
            )
        summary[split] = {
            "images": len(subset),
            "patients": None if image_level_split else len({r["patient_id"] for r in subset}),
            "groupingKeys": len({r["patient_id"] for r in subset}),
            "image_dimensions": sorted({
                f'{r["width"]}x{r["height"]}' for r in subset
            }),
            "pixel_counts": dict(total_pixels)
        }

    return {
        "researchOnly": True,
        "manifest": str(manifest.resolve()),
        "validRecords": len(records),
        "splitUnit": "image" if image_level_split else "patient",
        "patientLevelLeakageAudited": not image_level_split,
        "trainingRequiresImageLevelOptIn": image_level_split,
        "summary": summary,
        "issues": issues,
        "warnings": warnings,
        "passed": not issues
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--manifest", required=True, type=Path)
    parser.add_argument("--report", type=Path, default=None)
    args = parser.parse_args()
    if not args.manifest.is_file():
        parser.error("--manifest must point to an existing CSV")
    result = validate(args.manifest)
    rendered = json.dumps(result, indent=2, ensure_ascii=False)
    print(rendered)
    if args.report:
        args.report.parent.mkdir(parents=True, exist_ok=True)
        args.report.write_text(rendered + "\n", encoding="utf-8")
    raise SystemExit(0 if result["passed"] else 2)


if __name__ == "__main__":
    main()
