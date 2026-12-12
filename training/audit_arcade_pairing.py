#!/usr/bin/env python3
"""Evidence-only audit for pairing ARCADE syntax and stenosis images."""
import argparse
import hashlib
import json
from collections import Counter
from pathlib import Path

from PIL import Image


def load_coco(path):
    data = json.loads(Path(path).read_text(encoding="utf-8"))
    for key in ("images", "categories", "annotations"):
        if not isinstance(data.get(key), list):
            raise ValueError(f"{path}: expected list field '{key}'")

    images, image_ids = {}, set()
    for image in data["images"]:
        image_id = int(image["id"])
        name = str(image["file_name"]).strip()
        if image_id in image_ids:
            raise ValueError(f"{path}: duplicate COCO image id {image_id}")
        if not name:
            raise ValueError(f"{path}: image {image_id} has an empty file_name")
        width, height = int(image["width"]), int(image["height"])
        if width <= 0 or height <= 0:
            raise ValueError(f"{path}: image {name} has invalid dimensions {width}x{height}")
        if name in images:
            raise ValueError(f"{path}: duplicate file_name {name}")
        image_ids.add(image_id)
        images[name] = {"id": image_id, "width": width, "height": height}

    categories = {}
    for category in data["categories"]:
        category_id = int(category["id"])
        if category_id in categories:
            raise ValueError(f"{path}: duplicate COCO category id {category_id}")
        categories[category_id] = str(category.get("name", ""))

    counts, annotation_ids = Counter(), Counter()
    valid_ids, valid_category_ids = set(image_ids), set(categories)
    for ann in data["annotations"]:
        annotation_id = int(ann["id"])
        image_id = int(ann["image_id"])
        category_id = int(ann["category_id"])
        if image_id not in valid_ids:
            raise ValueError(f"{path}: annotation references unknown image_id {image_id}")
        if category_id not in valid_category_ids:
            raise ValueError(f"{path}: annotation references unknown category_id {category_id}")
        annotation_ids[annotation_id] += 1
        counts[category_id] += 1

    duplicate_ids = {str(k): v for k, v in annotation_ids.items() if v > 1}
    return images, categories, counts, {
        "annotationCount": sum(counts.values()),
        "duplicateAnnotationIdCount": sum(v - 1 for v in duplicate_ids.values()),
        "duplicateAnnotationIds": dict(list(sorted(duplicate_ids.items()))[:20]),
        "annotationIdsUnique": not duplicate_ids,
    }


def pixel_fingerprint(path):
    with Image.open(path) as image:
        rgb = image.convert("RGB")
        payload = f"{rgb.width}x{rgb.height}:".encode() + rgb.tobytes()
        return rgb.size, hashlib.sha256(payload).hexdigest()


def audit(syntax_json, stenosis_json, syntax_image_dir=None, stenosis_image_dir=None):
    syntax_images, syntax_categories, syntax_counts, syntax_integrity = load_coco(syntax_json)
    stenosis_images, stenosis_categories, stenosis_counts, stenosis_integrity = load_coco(stenosis_json)
    shared = sorted(set(syntax_images) & set(stenosis_images))
    syntax_only = sorted(set(syntax_images) - set(stenosis_images))
    stenosis_only = sorted(set(stenosis_images) - set(syntax_images))
    pixel_checks = []
    if syntax_image_dir is not None and stenosis_image_dir is not None:
        syntax_root, stenosis_root = Path(syntax_image_dir), Path(stenosis_image_dir)
        for name in shared:
            left, right = syntax_root / name, stenosis_root / name
            if not left.is_file() or not right.is_file():
                pixel_checks.append({"fileName": name, "status": "MISSING_IMAGE_FILE"})
                continue
            try:
                left_size, left_hash = pixel_fingerprint(left)
                right_size, right_hash = pixel_fingerprint(right)
                same = left_size == right_size and left_hash == right_hash
                pixel_checks.append({
                    "fileName": name, "status": "IDENTICAL_PIXELS" if same else "PIXELS_DIFFER",
                    "syntaxSize": list(left_size), "stenosisSize": list(right_size),
                    "syntaxPixelSha256": left_hash, "stenosisPixelSha256": right_hash,
                })
            except Exception as exc:
                pixel_checks.append({"fileName": name, "status": "IMAGE_READ_ERROR", "error": str(exc)})

    pixel_status_counts = Counter(item["status"] for item in pixel_checks)
    identical_pixel_pairs = pixel_status_counts["IDENTICAL_PIXELS"]
    pixel_difference_pairs = pixel_status_counts["PIXELS_DIFFER"]
    missing_image_pairs = pixel_status_counts["MISSING_IMAGE_FILE"]
    image_read_errors = pixel_status_counts["IMAGE_READ_ERROR"]
    identical = bool(shared) and len(pixel_checks) == len(shared) and identical_pixel_pairs == len(shared)
    annotation_ids_unique = syntax_integrity["annotationIdsUnique"] and stenosis_integrity["annotationIdsUnique"]
    return {
        "syntax": {"images": len(syntax_images), "categories": {str(k): v for k, v in sorted(syntax_categories.items())},
                   "annotationCountsByCategory": {str(k): syntax_counts[k] for k in sorted(syntax_counts)},
                   "integrity": syntax_integrity},
        "stenosis": {"images": len(stenosis_images), "categories": {str(k): v for k, v in sorted(stenosis_categories.items())},
                     "annotationCountsByCategory": {str(k): stenosis_counts[k] for k in sorted(stenosis_counts)},
                     "integrity": stenosis_integrity},
        "dataIntegrity": {"annotationIdsUnique": annotation_ids_unique,
                          "hasDuplicateAnnotationIds": not annotation_ids_unique,
                          "requiresDatasetOwnerClarification": not annotation_ids_unique},
        "matching": {
            "sharedFileNames": len(shared), "syntaxOnly": len(syntax_only), "stenosisOnly": len(stenosis_only),
            "examplesShared": shared[:10], "examplesSyntaxOnly": syntax_only[:10], "examplesStenosisOnly": stenosis_only[:10],
            "fileNameSetsMatch": bool(shared) and not syntax_only and not stenosis_only,
            "pixelIdentityChecked": bool(pixel_checks),
            "identicalPixelPairs": identical_pixel_pairs, "pixelDifferencePairs": pixel_difference_pairs,
            "missingImagePairs": missing_image_pairs, "imageReadErrors": image_read_errors,
            "pixelStatusCounts": dict(sorted(pixel_status_counts.items())),
            "pixelChecksSample": pixel_checks[:20],
            "allSharedFilesPixelIdentical": identical and not syntax_only and not stenosis_only,
        },
        "datasetRelationship": {
            "tasksAreSeparate": True,
            "pairingAuthorized": False,
            "reason": (
                "ARCADE syntax vessel-tree and stenosis/plaque tasks use separate image sets; "
                "matching filenames or pixels in a diagnostic sample does not establish a "
                "cross-task annotation pair. Do not merge masks."
            ),
        },
        "masksMerged": False, "trainingAuthorized": False,
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--syntax-json", required=True, type=Path)
    parser.add_argument("--stenosis-json", required=True, type=Path)
    parser.add_argument("--syntax-image-dir", type=Path)
    parser.add_argument("--stenosis-image-dir", type=Path)
    parser.add_argument("--report", type=Path)
    args = parser.parse_args()
    result = audit(args.syntax_json, args.stenosis_json, args.syntax_image_dir, args.stenosis_image_dir)
    rendered = json.dumps(result, indent=2, ensure_ascii=False)
    print(rendered)
    if args.report:
        args.report.parent.mkdir(parents=True, exist_ok=True)
        args.report.write_text(rendered + "\n", encoding="utf-8")


if __name__ == "__main__":
    main()
