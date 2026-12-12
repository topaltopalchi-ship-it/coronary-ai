#!/usr/bin/env python3
"""Audit whether ARCADE syntax vessel annotations can be paired with stenosis images.

This is an evidence-only preflight. It does not merge annotations or create masks.
"""
import argparse
import json
from collections import Counter
from pathlib import Path


def load_coco(path):
    data = json.loads(Path(path).read_text(encoding="utf-8"))
    for key in ("images", "categories", "annotations"):
        if not isinstance(data.get(key), list):
            raise ValueError(f"{path}: expected list field '{key}'")
    image_names = {}
    for image in data["images"]:
        name = str(image["file_name"])
        if name in image_names:
            raise ValueError(f"{path}: duplicate file_name {name}")
        image_names[name] = int(image["id"])
    categories = {int(c["id"]): str(c.get("name", "")) for c in data["categories"]}
    counts = Counter()
    for ann in data["annotations"]:
        image_id = int(ann["image_id"])
        if image_id not in set(image_names.values()):
            raise ValueError(f"{path}: annotation references unknown image_id {image_id}")
        counts[int(ann["category_id"])] += 1
    return image_names, categories, counts


def audit(syntax_json, stenosis_json):
    syntax_images, syntax_categories, syntax_counts = load_coco(syntax_json)
    stenosis_images, stenosis_categories, stenosis_counts = load_coco(stenosis_json)
    shared = sorted(set(syntax_images) & set(stenosis_images))
    syntax_only = sorted(set(syntax_images) - set(stenosis_images))
    stenosis_only = sorted(set(stenosis_images) - set(syntax_images))
    return {
        "syntax": {
            "images": len(syntax_images),
            "categories": {str(k): v for k, v in sorted(syntax_categories.items())},
            "annotationCountsByCategory": {str(k): syntax_counts[k] for k in sorted(syntax_counts)},
        },
        "stenosis": {
            "images": len(stenosis_images),
            "categories": {str(k): v for k, v in sorted(stenosis_categories.items())},
            "annotationCountsByCategory": {str(k): stenosis_counts[k] for k in sorted(stenosis_counts)},
        },
        "matching": {
            "sharedFileNames": len(shared),
            "syntaxOnly": len(syntax_only),
            "stenosisOnly": len(stenosis_only),
            "examplesShared": shared[:10],
            "examplesSyntaxOnly": syntax_only[:10],
            "examplesStenosisOnly": stenosis_only[:10],
            "canPairByExactFileName": bool(shared) and not syntax_only and not stenosis_only,
        },
        "masksMerged": False,
        "trainingAuthorized": False,
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--syntax-json", required=True, type=Path)
    parser.add_argument("--stenosis-json", required=True, type=Path)
    parser.add_argument("--report", type=Path)
    args = parser.parse_args()
    result = audit(args.syntax_json, args.stenosis_json)
    rendered = json.dumps(result, indent=2, ensure_ascii=False)
    print(rendered)
    if args.report:
        args.report.parent.mkdir(parents=True, exist_ok=True)
        args.report.write_text(rendered + "\\n", encoding="utf-8")
    # A zero-overlap split is still valuable audit evidence. Keep writing
    # reports for every split; the workflow summary will mark pairing unproven.


if __name__ == "__main__":
    main()
