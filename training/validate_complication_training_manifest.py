#!/usr/bin/env python3
"""Validate a frame-level, adjudicated multi-label complication training manifest."""
import csv
from collections import defaultdict
from pathlib import Path
from PIL import Image

FINDINGS = ("dissection", "perforation", "myocardial_bridge")
LABELS = {"PRESENT", "ABSENT", "INDETERMINATE", "NOT_ASSESSABLE"}
SPLITS = {"train", "val", "test"}
REQUIRED = {
    "split", "patient_id", "case_id", "source_id", "frame_index",
    "image_path", "view_identifier", "cardiac_phase",
    "adequate_visualization", "annotator_1", "annotator_2",
    "adjudication_status", "protocol_version",
    *(f"{name}_label" for name in FINDINGS),
}


def validate_manifest(path):
    path = Path(path).resolve()
    root = path.parent
    issues, warnings, rows = [], [], []
    with path.open("r", newline="", encoding="utf-8-sig") as handle:
        reader = csv.DictReader(handle)
        missing = REQUIRED - set(reader.fieldnames or [])
        if missing:
            raise ValueError(f"Missing columns: {sorted(missing)}")
        for line, row in enumerate(reader, 2):
            def issue(msg):
                issues.append(f"line {line}: {msg}")
            split = row["split"].strip().lower()
            patient = row["patient_id"].strip()
            case = row["case_id"].strip()
            source = row["source_id"].strip()
            frame = row["frame_index"].strip()
            image = (root / row["image_path"]).resolve()
            view = row["view_identifier"].strip()
            phase = row["cardiac_phase"].strip().upper()
            adequate = row["adequate_visualization"].strip().lower()
            a1, a2 = row["annotator_1"].strip(), row["annotator_2"].strip()
            adjudication = row["adjudication_status"].strip().upper()
            protocol = row["protocol_version"].strip()

            if split not in SPLITS: issue("split must be train, val or test")
            if not all((patient, case, source, protocol)): issue("patient/case/source/protocol IDs are required")
            if not frame.isdigit(): issue("frame_index must be a non-negative integer")
            if not image.is_relative_to(root):
                issue("image_path must remain inside manifest directory")
            elif not image.is_file():
                issue(f"image file does not exist: {row['image_path']}")
            else:
                try:
                    with Image.open(image) as frame_image:
                        frame_image.verify()
                except Exception:
                    issue(f"image file is unreadable or corrupt: {row['image_path']}")
            if not view: issue("view_identifier is required")
            if phase not in {"SYSTOLE", "DIASTOLE", "UNKNOWN"}: issue("invalid cardiac_phase")
            if adequate not in {"true", "false"}: issue("adequate_visualization must be true or false")
            if not a1 or not a2 or a1 == a2: issue("two distinct annotator IDs are required")
            if adjudication != "ADJUDICATED": issue("only adjudicated rows may enter training")
            labels = {}
            for finding in FINDINGS:
                label = row[f"{finding}_label"].strip().upper()
                if label not in LABELS: issue(f"invalid {finding}_label")
                if label == "ABSENT" and adequate != "true":
                    issue(f"{finding}_label ABSENT requires adequate_visualization=true")
                labels[finding] = label
            rows.append({
                "split": split, "patient_id": patient, "case_id": case,
                "source_id": source, "frame_index": frame, "image": str(image),
                "labels": labels,
            })

    split_patients = defaultdict(set)
    unique_frames = set()
    unique_images = set()
    for row in rows:
        split_patients[row["split"]].add(row["patient_id"])
        key = (row["source_id"], row["frame_index"])
        if key in unique_frames:
            issues.append(f"duplicate source_id/frame_index: {key}")
        unique_frames.add(key)
        if row["image"] in unique_images:
            issues.append(f"duplicate image path: {row['image']}")
        unique_images.add(row["image"])
    for split in SPLITS:
        if not split_patients[split]:
            issues.append(f"split '{split}' is empty")
    for a, b in (("train", "val"), ("train", "test"), ("val", "test")):
        overlap = split_patients[a] & split_patients[b]
        if overlap:
            issues.append(f"patient leakage between {a} and {b}: {sorted(overlap)[:5]}")

    usable_counts = {}
    for split in SPLITS:
        usable_counts[split] = {}
        subset = [r for r in rows if r["split"] == split]
        for finding in FINDINGS:
            labels = [r["labels"][finding] for r in subset]
            usable_counts[split][finding] = {
                "present": labels.count("PRESENT"),
                "absent": labels.count("ABSENT"),
                "excluded_uncertain": labels.count("INDETERMINATE") + labels.count("NOT_ASSESSABLE"),
            }
    for finding in FINDINGS:
        counts = usable_counts["train"][finding]
        if not counts["present"] or not counts["absent"]:
            issues.append(f"training split needs both PRESENT and ABSENT examples for {finding}")
        for split in ("val", "test"):
            if not usable_counts[split][finding]["present"] and not usable_counts[split][finding]["absent"]:
                warnings.append(f"{split} has no usable labels for {finding}")
    return {
        "researchOnly": True, "manifest": str(path), "rows": len(rows),
        "patientsBySplit": {s: len(split_patients[s]) for s in sorted(SPLITS)},
        "labelCounts": usable_counts, "issues": issues, "warnings": warnings,
        "passed": not issues, "clinicalTruthValidated": False,
    }


if __name__ == "__main__":
    import argparse, json, sys
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--manifest", required=True, type=Path)
    args = parser.parse_args()
    result = validate_manifest(args.manifest)
    print(json.dumps(result, indent=2))
    sys.exit(0 if result["passed"] else 2)
