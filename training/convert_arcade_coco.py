#!/usr/bin/env python3
"""Convert ARCADE *stenosis* COCO polygons into lesion-only 3-class PNG masks.

Labels: 0=background, 1=vessel segment (not provided by the stenosis subset),
2=stenosis lesion (COCO category ID 26). The stenosis annotations contain only
category 26; syntax vessel polygons must not be relabeled or paired by filename.
ARCADE's public release has no patient/sequence IDs, so generated grouping keys
explicitly identify image-level splits and must never be reported as patient IDs.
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


def convert(coco_json: Path, image_dir: Path, output_dir: Path, split: str):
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
    file_names = [str(item["file_name"]) for item in images.values()]
    if len(file_names) != len(set(file_names)):
        raise ValueError("duplicate COCO image file_name values")

    annotations_by_image = {image_id: [] for image_id in images}
    annotation_ids = set()
    for ann in data["annotations"]:
        annotation_id = int(ann["id"])
        if annotation_id in annotation_ids:
            raise ValueError(
                f"duplicate COCO annotation id {annotation_id}; "
                "dataset-owner clarification is required before conversion"
            )
        annotation_ids.add(annotation_id)
        image_id = int(ann["image_id"])
        category_id = int(ann["category_id"])
        if image_id not in images:
            raise ValueError(f"annotation references unknown image_id {image_id}")
        if category_id not in EXPECTED_CATEGORY_IDS:
            raise ValueError(f"annotation has unknown category_id {category_id}")
        if category_id != LESION_CATEGORY_ID:
            raise ValueError(
                "stenosis COCO annotations must use category_id 26 only; "
                f"category_id {category_id} belongs to syntax anatomy labels"
            )
        if ann.get("iscrowd", 0):
            raise ValueError(f"annotation {ann.get('id')}: crowd/RLE annotations require explicit review")
        annotations_by_image[image_id].append(ann)

    manifest_path = output_dir / "coronary_manifest.csv"
    existing_rows = []
    if manifest_path.exists():
        with manifest_path.open("r", newline="", encoding="utf-8") as handle:
            existing_rows = list(csv.DictReader(handle))
    existing_keys = {(r["split"], r["image_path"]) for r in existing_rows}

    # Validate every image, output path, and polygon before creating any output.
    # This prevents a malformed later annotation from leaving a partial dataset.
    plans = []
    planned_image_paths, planned_mask_paths = set(), set()
    image_root = image_dir.resolve()
    for image_id in sorted(images):
        item = images[image_id]
        file_name = str(item["file_name"])
        relative_name = safe_relative_path(file_name)
        source_path = (image_root / relative_name).resolve()
        if not source_path.is_relative_to(image_root) or not source_path.is_file():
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
        if (split, image_rel.as_posix()) in existing_keys:
            raise ValueError(f"image already exists in manifest for split {split}: {file_name}")
        if image_rel in planned_image_paths or mask_rel in planned_mask_paths:
            raise ValueError(f"multiple COCO images resolve to the same output path: {file_name}")
        if image_dest.exists() or mask_dest.exists():
            raise FileExistsError(f"refusing to overwrite converted data for {file_name}")

        ordered_annotations = sorted(
            annotations_by_image[image_id], key=lambda a: int(a["category_id"])
        )
        validated_polygons = []
        for ann in ordered_annotations:
            polygons = polygon_points(
                ann.get("segmentation"), width, height, ann.get("id", "unknown")
            )
            validated_polygons.extend((2, points) for points in polygons)

        planned_image_paths.add(image_rel)
        planned_mask_paths.add(mask_rel)
        plans.append((image_id, source_path, image_rel, mask_rel, width, height, validated_polygons))

    output_dir.mkdir(parents=True, exist_ok=True)
    new_rows = []
    for image_id, source_path, image_rel, mask_rel, width, height, validated_polygons in plans:
        image_dest, mask_dest = output_dir / image_rel, output_dir / mask_rel
        image_dest.parent.mkdir(parents=True, exist_ok=True)
        mask_dest.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(source_path, image_dest)

        mask = Image.new("L", (width, height), 0)
        draw = ImageDraw.Draw(mask)
        # This subset contains lesion polygons only; vessel pixels are not inferred.
        for label, points in validated_polygons:
            draw.polygon(points, fill=label)
        mask.save(mask_dest, format="PNG")
        new_rows.append({
            "split": split,
            "patient_id": f"ARCADE_IMAGE_LEVEL_{split}_{image_id}",
            "image_path": image_rel.as_posix(),
            "mask_path": mask_rel.as_posix(),
        })

    all_rows = existing_rows + new_rows
    with manifest_path.open("w", newline="", encoding="utf-8") as handle:
        writer = csv.DictWriter(handle, fieldnames=["split", "patient_id", "image_path", "mask_path"])
        writer.writeheader()
        writer.writerows(all_rows)
    metadata_path = output_dir / "dataset_metadata.json"
    metadata = {
        "dataset": "ARCADE",
        "subset": "stenosis",
        "splitUnit": "image",
        "patientIdentifiersAvailable": False,
        "patientLevelLeakageAudited": False,
        "splitSource": "official_dataset_split",
        "maskLabels": {
            "0": "background",
            "1": "vessel_segments_not_provided_by_stenosis_subset",
            "2": "stenosis_lesion"
        },
        "annotationSemantics": {
            "lesionOnly": True,
            "vesselMaskAvailable": False,
            "vesselMaskSource": None
        },
        "warning": (
            "The stenosis subset annotates category 26 (stenosis) only; it does not "
            "provide vessel masks. Do not infer vessel pixels or merge syntax masks "
            "without verified image correspondence and geometry. ARCADE public "
            "metadata also has no patient/sequence IDs; split unit is image."
        )
    }
    metadata_path.write_text(json.dumps(metadata, indent=2) + "\n", encoding="utf-8")
    print(f"CONVERTED_IMAGES={len(new_rows)}")
    print(f"TOTAL_MANIFEST_IMAGES={len(all_rows)}")
    print(f"MANIFEST={manifest_path}")
    print("SPLIT_UNIT=image; patient-level leakage cannot be audited from public ARCADE metadata.")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--coco-json", required=True, type=Path)
    parser.add_argument("--image-dir", required=True, type=Path)
    parser.add_argument("--output-dir", required=True, type=Path)
    parser.add_argument("--split", required=True, choices=["train", "val", "test"])
    args = parser.parse_args()
    for path in (args.coco_json, args.image_dir):
        if not path.exists():
            parser.error(f"path does not exist: {path}")
    convert(args.coco_json, args.image_dir, args.output_dir, args.split)


if __name__ == "__main__":
    main()
