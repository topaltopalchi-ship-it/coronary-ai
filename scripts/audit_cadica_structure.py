#!/usr/bin/env python3
"""Conservative structural audit of a CADICA-style dataset archive.

This script inventories patient/video/frame/box annotation relationships only.
It deliberately does not parse box class semantics or convert labels to COCO,
because category encoding must be verified against the exact release documentation.
It does not read metadata.xlsx or emit clinical patient metadata.
"""
import argparse
import json
import re
from pathlib import Path

IMAGE_EXTENSIONS = {".png", ".jpg", ".jpeg", ".tif", ".tiff"}


def trailing_number(value):
    match = re.search(r"(\d+)$", str(value))
    return int(match.group(1)) if match else None


def read_integer_tokens(path):
    text = path.read_text(encoding="utf-8", errors="replace")
    return {int(token) for token in re.findall(r"(?<![A-Za-z])\d+", text)}


def audit(root):
    root = Path(root)
    patient_records = {}
    videos = []
    warnings = []

    for cohort_dir in sorted(p for p in root.iterdir() if p.is_dir()) if root.is_dir() else []:
        for patient_dir in sorted(p for p in cohort_dir.iterdir() if p.is_dir() and re.fullmatch(r"p\d+", p.name, re.I)):
            patient_id = patient_dir.name
            patient_records.setdefault(patient_id, set()).add(cohort_dir.name)
            for video_dir in sorted(p for p in patient_dir.iterdir() if p.is_dir() and re.fullmatch(r"v\d+", p.name, re.I)):
                input_dir = video_dir / "input"
                if not input_dir.is_dir():
                    warnings.append(f"{cohort_dir.name}/{patient_id}/{video_dir.name}: missing input/ directory")
                    continue

                frames = sorted(p for p in input_dir.rglob("*") if p.is_file() and p.suffix.lower() in IMAGE_EXTENSIONS)
                frame_ids = {trailing_number(p.stem) for p in frames}
                frame_ids.discard(None)

                selected_files = sorted(video_dir.glob("*_selectedFrames.txt"))
                selected_ids = set()
                if len(selected_files) == 1:
                    selected_ids = read_integer_tokens(selected_files[0])
                elif not selected_files:
                    warnings.append(f"{cohort_dir.name}/{patient_id}/{video_dir.name}: selectedFrames file missing")
                else:
                    warnings.append(f"{cohort_dir.name}/{patient_id}/{video_dir.name}: multiple selectedFrames files")

                gt_dir = video_dir / "groundtruth"
                gt_files = sorted(gt_dir.glob("*.txt")) if gt_dir.is_dir() else []
                gt_frame_ids = {trailing_number(p.stem) for p in gt_files}
                gt_frame_ids.discard(None)
                gt_line_count = 0
                empty_gt_files = []
                for gt_file in gt_files:
                    lines = [line for line in gt_file.read_text(encoding="utf-8", errors="replace").splitlines() if line.strip()]
                    gt_line_count += len(lines)
                    if not lines:
                        empty_gt_files.append(gt_file.name)

                videos.append({
                    "cohort": cohort_dir.name,
                    "patient_id": patient_id,
                    "video_id": video_dir.name,
                    "frame_file_count": len(frames),
                    "frame_ids_detected": len(frame_ids),
                    "selected_frame_ids": len(selected_ids),
                    "selected_frames_missing_from_input": sorted(selected_ids - frame_ids),
                    "groundtruth_file_count": len(gt_files),
                    "groundtruth_annotation_line_count": gt_line_count,
                    "groundtruth_frames_not_in_selected_list": sorted(gt_frame_ids - selected_ids) if selected_files else [],
                    "groundtruth_frames_missing_from_input": sorted(gt_frame_ids - frame_ids),
                    "empty_groundtruth_files": empty_gt_files,
                })

    patient_ids = sorted(patient_records)
    report = {
        "scope": "CADICA archive structure and annotation inventory only; no clinical validation, license verification, or pixel-mask assessment",
        "root": str(root),
        "patient_count_detected": len(patient_ids),
        "patient_ids": patient_ids,
        "cohort_membership": {key: sorted(value) for key, value in sorted(patient_records.items())},
        "video_count_detected": len(videos),
        "videos": videos,
        "warnings": warnings,
        "clinical_metadata_file_present": (root / "metadata.xlsx").is_file(),
        "clinical_metadata_read": False,
        "box_coordinate_semantics": "not_parsed",
        "box_category_semantics": "not_parsed",
        "patient_level_split": "not_assessed; preserve patient_id as grouping key",
        "rights_status": "must be verified separately for exact dataset version",
    }
    report["structural_review_passed"] = bool(videos) and not warnings and all(
        not item["selected_frames_missing_from_input"]
        and not item["groundtruth_frames_missing_from_input"]
        and not item["groundtruth_frames_not_in_selected_list"]
        and not item["empty_groundtruth_files"]
        for item in videos
    )
    return report


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--root", required=True, help="Extracted CADICA root directory")
    parser.add_argument("--output", default="cadica_structure_audit.json")
    args = parser.parse_args()
    result = audit(args.root)
    Path(args.output).write_text(json.dumps(result, indent=2), encoding="utf-8")
    print(json.dumps(result, indent=2))
    if not result["structural_review_passed"]:
        raise SystemExit(2)


if __name__ == "__main__":
    main()
