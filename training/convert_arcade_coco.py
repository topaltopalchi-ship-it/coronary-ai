#!/usr/bin/env python3
"""Convert ARCADE *stenosis* COCO polygons into 3-class PNG masks.

Labels: 0=background, 1=coronary vessel segment (COCO category IDs 1..25),
2=stenosis lesion (COCO category ID 26). Requires a verified patient map.
This converter is for the ARCADE stenosis subset, never the syntax subset.
"""
import argparse
import csv
import json
import math
import shutil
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


def safe_relative_path(file_name: str):
    rel = PurePosixPath(file_name)
    if rel.is_absolute() or ".." in rel.parts or not rel.parts:
        raise ValueError(f"unsafe COCO file_name path: {file_name}")
    return Path(*rel.parts)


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
    if len(categories) != len(data["categories"]) or set(categories) != EXPECTED_CATEGORY_IDS:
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
    manifest_path = output_dir / "coronary_manifest.csv"
    existing_rows = []
    if manifest_path.exists():
        with manifest_path.open("r", newline="", encoding="utf-8") as handle:
            existing_rows = list(csv.DictReader(handle))
    existing_keys = {(r["split"], r["image_path"]) for r in existing_rows}
    new_rows = []

    for image_id in sorted(images):
        item = images[image_id]
        file_name = str(item["file_name"])
        relative_name = safe_relative_path(file_name)
        source_path = (image_dir / relative_name).resolve()
        if not source_path.is_relative_to(image_dir.resolve()) or not source_path.is_file():
            raise FileNotFoundError(f"COCO image is missing or outside image directory: {file_name}")
        width, height = int(item["width"]), int(item["height"])
        if width <= 0 or height <= 0:
            raise ValueError(f"image {file_name}: invalid COCO dimensions")
        with Image.open(source_path) as source:
            if source.size != (width, height):
                raise ValueError(
                    f"image {file_name}: COCO size {(width, height)} != actual size {source.size}"
                )

        image_rel = Path("images") / split / relative_name
        mask_rel = Path("masks") / split / relative_name.with_suffix(".png")
        image_dest, mask_dest = output_dir / image_rel, output_dir / mask_rel
        key = (split, image_rel.as_posix())
        if key in existing_keys:
            raise ValueError(f"image already exists in manifest for split {split}: {file_name}")
        if image_dest.exists() or mask_dest.exists():
            raise FileExistsError(f"refusing to overwrite converted data for {file_name}")
        image_dest.parent.mkdir(parents=True, exist_ok=True)
        mask_dest.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(source_path, image_dest)

        mask = Image.new("L", (width, height), 0)
        draw = ImageDraw.Draw(mask)
        # Category 26 is drawn last so lesion pixels take precedence over vessel pixels.
        ordered = sorted(annotations_by_image[image_id], key=lambda a: int(a["category_id"]))
        for ann in ordered:
            label = 2 if int(ann["category_id"]) == LESION_CATEGORY_ID else 1
            polygons = polygon_points(ann.get("segmentation"), width, height, ann.get("id", "unknown"))
            for points in polygons:
                draw.polygon(points, fill=label)
        mask.save(mask_dest, format="PNG")
        new_rows.append({
            "split": split,
            "patient_id": patients[file_name],
            "image_path": image_rel.as_posix(),
            "mask_path": mask_rel.as_posix(),
        })

    all_rows = existing_rows + new_rows
    with manifest_path.open("w", newline="", encoding="utf-8") as handle:
        writer = csv.DictWriter(handle, fieldnames=["split", "patient_id", "image_path", "mask_path"])
        writer.writeheader()
        writer.writerows(all_rows)
    print(f"CONVERTED_IMAGES={len(new_rows)}")
    print(f"TOTAL_MANIFEST_IMAGES={len(all_rows)}")
    print(f"MANIFEST={manifest_path}")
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
