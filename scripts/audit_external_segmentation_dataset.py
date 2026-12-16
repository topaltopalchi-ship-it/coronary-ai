#!/usr/bin/env python3
"""Audit an external coronary vessel image/mask folder pair without importing it.

Expected layout:
  ROOT/images/*.(png|jpg|jpeg|tif|tiff)
  ROOT/masks/*.(png|jpg|jpeg|tif|tiff)

This checks file pairing only. It does not validate clinical annotation quality,
patient identity, licensing, or patient-level split independence.
"""
import argparse
import hashlib
import json
from collections import Counter
from pathlib import Path

EXTENSIONS = {".png", ".jpg", ".jpeg", ".tif", ".tiff"}


def file_hash(path):
    digest = hashlib.sha256()
    with path.open("rb") as handle:
        for chunk in iter(lambda: handle.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def collect(folder):
    return sorted(
        path for path in folder.rglob("*")
        if path.is_file() and path.suffix.lower() in EXTENSIONS
    )


def audit(root):
    root = Path(root)
    image_dir, mask_dir = root / "images", root / "masks"
    if not image_dir.is_dir() or not mask_dir.is_dir():
        raise ValueError("Expected both images/ and masks/ directories")

    images, masks = collect(image_dir), collect(mask_dir)
    image_map, mask_map = {}, {}
    for path in images:
        image_map.setdefault(path.stem, []).append(path)
    for path in masks:
        mask_map.setdefault(path.stem, []).append(path)

    image_keys, mask_keys = set(image_map), set(mask_map)
    duplicate_image_stems = sorted(k for k, v in image_map.items() if len(v) > 1)
    duplicate_mask_stems = sorted(k for k, v in mask_map.items() if len(v) > 1)
    missing_masks = sorted(image_keys - mask_keys)
    orphan_masks = sorted(mask_keys - image_keys)
    paired = sorted(image_keys & mask_keys)

    image_hashes = Counter(file_hash(p) for p in images)
    mask_hashes = Counter(file_hash(p) for p in masks)

    return {
        "scope": "external image-mask file pairing audit only; not clinical or patient-level validation",
        "root": str(root),
        "image_count": len(images),
        "mask_count": len(masks),
        "unique_image_stems": len(image_keys),
        "unique_mask_stems": len(mask_keys),
        "paired_stem_count": len(paired),
        "images_without_masks": missing_masks,
        "masks_without_images": orphan_masks,
        "duplicate_image_stems": duplicate_image_stems,
        "duplicate_mask_stems": duplicate_mask_stems,
        "duplicate_image_content_groups": sum(1 for n in image_hashes.values() if n > 1),
        "duplicate_mask_content_groups": sum(1 for n in mask_hashes.values() if n > 1),
        "pairing_passed": bool(images) and bool(masks) and not (
            missing_masks or orphan_masks or duplicate_image_stems or duplicate_mask_stems
        ) and len(images) == len(masks),
        "patient_level_split_check": "not_assessed",
        "clinical_mask_quality": "not_assessed",
        "license_and_data_rights": "not_assessed",
    }


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--root", required=True, help="Folder containing images/ and masks/")
    parser.add_argument("--output", default="external_segmentation_audit.json")
    args = parser.parse_args()
    report = audit(args.root)
    Path(args.output).write_text(json.dumps(report, indent=2), encoding="utf-8")
    print(json.dumps(report, indent=2))
    if not report["pairing_passed"]:
        raise SystemExit(2)


if __name__ == "__main__":
    main()
