#!/usr/bin/env python3
"""Convert ARCADE *stenosis* COCO polygons into 3-class PNG masks.

Labels: 0=background, 1=coronary vessel segment (COCO category IDs 1..25),
2=stenosis lesion (COCO category ID 26).

A patient map is mandatory. Do not invent patient IDs from image names or image
IDs: training is blocked until a verified image-to-patient mapping is supplied.
This converter is for the ARCADE stenosis subset, never the syntax subset.
"""
import argparse
import csv
import json
import math
from pathlib import Path, PurePosixPath
from PIL import Image, ImageDraw

VESSEL_CATEGORY_IDS = set(range(1, 26))
LESION_CATEGORY_ID = 26
EXPECTED_CATEGORY_IDS = VESSEL_CATEGORY_IDS | {LESION_CATEGORY_ID}


def load_patient_map(path: Path):
    mapping = {}
    with path.open("r", newline="", encoding="utf-8-sig") as handle:
        reader = csv.DictReader(handle)
        required = {"file_name", "patient_id"}
        if not reader.fieldnames or not required.issubset(reader.fieldnames):
            raise ValueError("patient map CSV must contain file_name,patient_id")
        for line, row in enumerate(reader, start=2):
            name = (row.get("file_name") or "").strip()
            patient = (row.get("patient_id") or "").strip()
            if not name or not patient:
                raise ValueError(f"patient map line {line}: file_name and patient_id are required")
            if name in mapping:
                raise ValueError(f"patient map contains duplicate file_name: {name}")
            mapping[name] = patient
    return mapping


def safe_image_path(image_dir: Path, file_name: str):
    rel = PurePosixPath(file_name)
    if rel.is_absolute() or ".." in rel.parts:
        raise ValueError(f"unsafe COCO file_name path: {file_name}")
    path = (image_dir / Path(*rel.parts)).resolve()
    if not path.is_relative_to(image_dir.resolve()):
        raise ValueError(f"COCO file_name escapes image directory: {file_name}")
    if not path.is_file():
        raise FileNotFoundError(f"COCO image does not exist: {path}")
    return path


def polygon_points(segmentation, image_width, image_height, annotation_id):
    if not isinstance(segmentation, list) or not segmentation:
        raise ValueError(f"annotation {annotation_id}: expected polygon segmentation list (RLE is unsupported)")
    polygons = []
    for polygon in segmentation:
        if not isinstance(polygon, list) or len(polygon) < 6 or len(polygon) % 2:
            raise ValueError(f"annotation {annotation_id}: polygon must contain at least 3 XY points")
        points = []
        for i in range(0, len(polygon), 2):
            x, y = float(polygon[i]), float(polygon[i + 1])
            if not math.isfinite(x) or not math.isfinite(y):
                raise ValueError(f"annotation {annotation_id}: non-finite polygon coordinate")
            if x < 0 or y < 0 or x > image_width or y > image_height:
                raise ValueError(f"annotation {annotation_id}: polygon coordinate outside image bounds")
            points.append((x, y))
        polygons.append(points)
    return polygons


def convert(coco_json: Path, image_dir: Path, output_dir: Path, patient_map_csv: Path, split: str):
    if split not in {"train", "val", "test"}:
        raise ValueError("split must be train, val, or test")
    data = json.loads(coco_json.read_text(encoding="utf-8"))
    for key in ("images", "categories", "annotations"):
        if not isinstance(data.get(key), list):
            raise ValueError(f"COCO JSON must contain a list named '{key}'")

    categories = {int(c["id"]): c for c in data["categories"]}
    if set(categories) != EXPECTED_CATEGORY_IDS:
        raise ValueError(
            "unexpected ARCADE stenosis categories; expected IDs 1..26, "
            f"found {sorted(categories)}"
        )
    images = {}
    for item in data["images"]:
        image_id = int(item["id"])
        if image_id in images:
            raise ValueError(f"duplicate COCO image id: {image_id}")
        images[image_id] = item

    patients = load_patient_map(patient_map_csv)
    file_names = [str(item["file_name"]) for item in images.values()]
    if len(file_names) != len(set(file_names)):
        raise ValueError("duplicate COCO image file_name values")
    missing_patient = sorted(set(file_names) - set(patients))
    extra_patient = sorted(set(patients) - set(file_names))
    if missing_patient or extra_patient:
        raise ValueError(
            f"patient map mismatch: missing={missing_patient[:5]}, extra={extra_patient[:5]}"
        )

    annotations_by_image = {image_id: [] for image_id in images}
    for ann in data["annotations"]:
        image_id = int(ann["image_id"])
        category_id = int(ann["category_id"])
        if image_id not in images:
            raise ValueError(f"annotation references unknown image_id {image_id}")
        if category_id not in EXPECTED_CATEGORY_IDS:
            raise ValueError(f"annotation has unknown category_id {category_id}")
        if ann.get("iscrowd", 0):
            raise ValueError(f"annotation {ann.get('id')}: crowd/RLE annotations require explicit review")
        annotations_by_image[image_id].append(ann)

    output_dir.mkdir(parents=True, exist_ok=True)
    mask_dir = output_dir / "masks"
    mask_dir.mkdir(parents=True, exist_ok=True)
    manifest_rows = []
    for image_id in sorted(images):
        item = images[image_id]
        file_name = str(item["file_name"])
        image_path = safe_image_path(image_dir, file_name)
        width, height = int(item["width"]), int(item["height"])
        if width <= 0 or height <= 0:
            raise ValueError(f"image {file_name}: invalid COCO dimensions")
        with Image.open(image_path) as source:
            if source.size != (width, height):
                raise ValueError(
                    f"image {file_name}: COCO size {(width, height)} != actual size {source.size}"
                )
        mask = Image.new("L", (width, height), 0)
        draw = ImageDraw.Draw(mask)
        for ann in annotations_by_image[image_id]:
            label = 2 if int(ann["category_id"]) == LESION_CATEGORY_ID else 1
            polygons = polygon_points(ann.get("segmentation"), width, height, ann.get("id", "unknown"))
            for points in polygons:
                # Lesion label 2 always takes precedence over vessel label 1.
                if label == 2:
                    draw.polygon(points, fill=2)
                else:
                    # Do not overwrite lesion pixels already rasterized.
                    vessel = Image.new("L", (width, height), 0)
                    ImageDraw.Draw(vessel).polygon(points, fill=1)
                    import numpy as np
                    current = __import__("numpy").asarray(mask).copy()
                    incoming = __import__("numpy").asarray(vessel)
                    current[(current == 0) & (incoming == 1)] = 1
                    mask = Image.fromarray(current.astype("uint8"), mode="L")
                    draw = ImageDraw.Draw(mask)

        stem = Path(file_name).stem
        if any(row["mask_path"] == f"masks/{stem}.png" for row in manifest_rows):
            raise ValueError(f"duplicate output mask stem: {stem}")
        mask_rel = f"masks/{stem}.png"
        mask.save(output_dir / mask_rel, format="PNG")
        manifest_rows.append({
            "split": split,
            "patient_id": patients[file_name],
            "image_path": str(Path("images") / file_name).replace("\\", "/"),
            "mask_path": mask_rel,
        })

    manifest = output_dir / "coronary_manifest.csv"
    with manifest.open("w", newline="", encoding="utf-8") as handle:
        writer = csv.DictWriter(handle, fieldnames=["split", "patient_id", "image_path", "mask_path"])
        writer.writeheader()
        writer.writerows(manifest_rows)
    print(f"CONVERTED_IMAGES={len(manifest_rows)}")
    print(f"MANIFEST={manifest}")
    print("LABELS: 0=background, 1=vessel, 2=stenosis lesion")
    print("PATIENT IDS: supplied by verified patient map; not inferred")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--coco-json", required=True, type=Path)
    parser.add_argument("--image-dir", required=True, type=Path)
    parser.add_argument("--output-dir", required=True, type=Path)
    parser.add_argument("--patient-map", required=True, type=Path)
    parser.add_argument("--split", required=True, choices=["train", "val", "test"])
    args = parser.parse_args()
    for path in (args.coco_json, args.image_dir, args.patient_map):
        if not path.exists():
            parser.error(f"path does not exist: {path}")
    convert(args.coco_json, args.image_dir, args.output_dir, args.patient_map, args.split)


if __name__ == "__main__":
    main()
