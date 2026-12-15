#!/usr/bin/env python3
"""Build a local-only, patient-split-safe index for one complication region.

Only independent expert masks are referenced. Reviewer masks are not averaged
or merged. Generic agreed-absent masks are mapped to the requested region as
valid all-zero targets; present cases without that exact region are omitted,
not relabelled as negative.
"""
import argparse
import hashlib
import json
from collections import Counter, defaultdict
from pathlib import Path, PurePosixPath

from training.validate_complication_expert_mask_manifest import validate

COMPLICATION_REGIONS = {
    "dissection": {"intimal_flap", "false_lumen", "dissection_extent"},
    "perforation": {"extravascular_contrast"},
    "myocardial_bridge": {"bridged_segment", "systolic_compression", "diastolic_release"},
}
SPLITS = {"train", "val", "test"}


def _safe_relative(value, description):
    if not isinstance(value, str) or not value.strip() or "\\" in value:
        raise ValueError(f"{description} must be a non-empty POSIX relative path")
    path = PurePosixPath(value)
    if path.is_absolute() or any(part in {"", ".", ".."} for part in path.parts):
        raise ValueError(f"{description} must not be absolute or traverse directories")
    return value


def _sha256(path):
    digest = hashlib.sha256()
    with Path(path).open("rb") as handle:
        for chunk in iter(lambda: handle.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def build_dataset_index(manifest_path, inventory_path, dataset_root, mask_root,
                        complication_type, region, output_path):
    if complication_type not in COMPLICATION_REGIONS:
        raise ValueError("unsupported complication_type")
    if region not in COMPLICATION_REGIONS[complication_type]:
        raise ValueError("region is not valid for the selected complication_type")

    manifest_path, inventory_path, output_path = (
        Path(manifest_path).resolve(), Path(inventory_path).resolve(), Path(output_path).resolve()
    )
    root, masks = Path(dataset_root).resolve(), Path(mask_root).resolve()
    if output_path == root or output_path.is_relative_to(root):
        raise ValueError("dataset index output must be outside source dataset root")
    if output_path == masks or output_path.is_relative_to(masks):
        raise ValueError("dataset index output must be outside mask root")
    if output_path in {manifest_path, inventory_path}:
        raise ValueError("dataset index output must not overwrite an input")

    validation = validate(manifest_path, inventory_path, root, masks)
    if validation.get("valid") is not True:
        raise ValueError("expert mask manifest validation did not pass")
    manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
    inventory_payload = json.loads(inventory_path.read_text(encoding="utf-8"))
    assets_by_case = {asset["case_id"]: asset for asset in inventory_payload["assets"]}
    records, patients_by_split = [], defaultdict(set)
    counts = Counter()
    seen = set()

    for item in manifest["masks"]:
        if item["complication_type"] != complication_type:
            continue
        if item["split"] not in SPLITS:
            continue
        if item["label"] == "present":
            if item["region"] != region:
                continue
        elif item["label"] == "absent":
            if item["region"] != "__negative__":
                continue
        else:
            raise ValueError("unexpected label in validated mask manifest")

        identity = (item["case_id"], item["frame_index"], item["reviewer_id"], region)
        if identity in seen:
            raise ValueError("duplicate training sample identity for selected region")
        seen.add(identity)

        frame_path = _safe_relative(item["source_frame_path"], "source frame path")
        mask_path = _safe_relative(item["mask_file"], "mask path")
        asset = assets_by_case.get(item["case_id"])
        if asset is None:
            raise ValueError("mask case is absent from frame asset inventory")
        source_path = _safe_relative(asset["source_path"], "source path")
        records.append({
            "schema": "coronary-ai.complication-segmentation-sample",
            "version": 1,
            "case_id": item["case_id"],
            "patient_group_id": item["patient_group_id"],
            "split": item["split"],
            "complication_type": complication_type,
            "region": region,
            "source_mode": item["source_mode"],
            "source_id": item["source_id"],
            "source_sha256": item["source_sha256"],
            "source_path": source_path,
            "frame_index": item["frame_index"],
            "source_frame_path": frame_path,
            "source_frame_sha256": item["source_frame_sha256"],
            "reviewer_id": item["reviewer_id"],
            "reviewer_discipline": item["reviewer_discipline"],
            "label": item["label"],
            "mask_path": mask_path,
            "mask_sha256": item["mask_sha256"],
            "width": item["mask_width"],
            "height": item["mask_height"],
            "researchOnly": True,
            "clinicalValidityEstablished": False,
        })
        patients_by_split[item["split"]].add(item["patient_group_id"])
        counts[(item["split"], item["label"])] += 1

    if not records:
        raise ValueError("no eligible expert masks match the selected complication and region")
    if not counts[("train", "present")] or not counts[("train", "absent")]:
        raise ValueError("training split must contain both present-region and agreed-absent samples")

    output_path.parent.mkdir(parents=True, exist_ok=True)
    records.sort(key=lambda row: (
        row["split"], row["case_id"], row["frame_index"], row["reviewer_id"]
    ))
    with output_path.open("w", encoding="utf-8", newline="\n") as handle:
        for record in records:
            handle.write(json.dumps(record, sort_keys=True) + "\n")

    by_split = {}
    for split in sorted(SPLITS):
        by_split[split] = {
            "sampleCount": sum(count for (s, _), count in counts.items() if s == split),
            "patientCount": len(patients_by_split[split]),
            "presentMaskCount": counts[(split, "present")],
            "absentMaskCount": counts[(split, "absent")],
        }
    return {
        "schema": "coronary-ai.complication-segmentation-index-report",
        "version": 1,
        "valid": True,
        "complicationType": complication_type,
        "region": region,
        "sampleCount": len(records),
        "countsBySplit": by_split,
        "independentReviewerMasksPreserved": True,
        "patientSplitLeakageDetected": False,
        "researchOnly": True,
        "clinicalValidityEstablished": False,
        "note": "Positive cases without this exact region are omitted, not converted to negatives.",
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--mask-manifest", required=True, type=Path)
    parser.add_argument("--frame-inventory", required=True, type=Path)
    parser.add_argument("--dataset-root", required=True, type=Path)
    parser.add_argument("--mask-root", required=True, type=Path)
    parser.add_argument("--complication-type", required=True,
                        choices=sorted(COMPLICATION_REGIONS))
    parser.add_argument("--region", required=True)
    parser.add_argument("--output-jsonl", required=True, type=Path)
    parser.add_argument("--report", required=True, type=Path)
    args = parser.parse_args()
    report = build_dataset_index(
        args.mask_manifest, args.frame_inventory, args.dataset_root, args.mask_root,
        args.complication_type, args.region, args.output_jsonl
    )
    args.report.parent.mkdir(parents=True, exist_ok=True)
    args.report.write_text(json.dumps(report, indent=2, sort_keys=True) + "\n", encoding="utf-8")
    print(json.dumps(report, indent=2, sort_keys=True))


if __name__ == "__main__":
    main()
