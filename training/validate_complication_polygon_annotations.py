#!/usr/bin/env python3
"""Validate expert polygon annotations for complication segmentation research.

This validates annotation geometry and reviewer agreement only. It does not
rasterize masks, infer pathology, merge reviewer contours, or train a model.
"""
import argparse
import json
import math
import re
from collections import defaultdict
from pathlib import Path

SCHEMA = "coronary-ai.complication-polygon-annotations"
TYPES = {"dissection", "perforation", "myocardial_bridge"}
SPLITS = {"train", "val", "test", "excluded"}
LABELS = {"present", "absent", "indeterminate"}
SHA256 = re.compile(r"^[a-f0-9]{64}$")
REGIONS = {
    "dissection": {"intimal_flap", "false_lumen", "dissection_extent"},
    "perforation": {"extravascular_contrast"},
    "myocardial_bridge": {"bridged_segment", "systolic_compression", "diastolic_release"},
}
REQUIRED = {
    "schema", "version", "case_id", "patient_group_id", "split",
    "complication_type", "source_id", "source_sha256", "source_mode",
    "frame_index", "reviewer_id", "reviewer_discipline", "label",
    "polygons", "reviewed_at_epoch_ms", "governance_reference", "deidentified",
}


def _orientation(a, b, c):
    return (b[0] - a[0]) * (c[1] - a[1]) - (b[1] - a[1]) * (c[0] - a[0])


def _on_segment(a, b, p, eps=1e-12):
    return (min(a[0], b[0]) - eps <= p[0] <= max(a[0], b[0]) + eps
            and min(a[1], b[1]) - eps <= p[1] <= max(a[1], b[1]) + eps
            and abs(_orientation(a, b, p)) <= eps)


def _segments_intersect(a, b, c, d):
    o1, o2 = _orientation(a, b, c), _orientation(a, b, d)
    o3, o4 = _orientation(c, d, a), _orientation(c, d, b)
    if ((o1 > 0 and o2 < 0) or (o1 < 0 and o2 > 0)) and ((o3 > 0 and o4 < 0) or (o3 < 0 and o4 > 0)):
        return True
    return (_on_segment(a, b, c) or _on_segment(a, b, d)
            or _on_segment(c, d, a) or _on_segment(c, d, b))


def _validate_polygon(points):
    if not isinstance(points, list) or len(points) < 3:
        raise ValueError("polygon requires at least three vertices")
    normalized = []
    for point in points:
        if not isinstance(point, list) or len(point) != 2:
            raise ValueError("polygon vertices must be [x, y] pairs")
        x, y = point
        if any(not isinstance(v, (int, float)) or isinstance(v, bool) or not math.isfinite(v) for v in (x, y)):
            raise ValueError("polygon coordinates must be finite numbers")
        if not (0 <= x <= 1 and 0 <= y <= 1):
            raise ValueError("polygon coordinates must be normalized to [0,1]")
        normalized.append((float(x), float(y)))
    if len(set(normalized)) != len(normalized):
        raise ValueError("polygon vertices must be unique")
    twice_area = sum(
        normalized[i][0] * normalized[(i + 1) % len(normalized)][1]
        - normalized[(i + 1) % len(normalized)][0] * normalized[i][1]
        for i in range(len(normalized))
    )
    if abs(twice_area) <= 1e-10:
        raise ValueError("polygon area must be positive")
    count = len(normalized)
    for i in range(count):
        a, b = normalized[i], normalized[(i + 1) % count]
        for j in range(i + 1, count):
            if j == i or j == (i + 1) % count or (j + 1) % count == i:
                continue
            c, d = normalized[j], normalized[(j + 1) % count]
            if _segments_intersect(a, b, c, d):
                raise ValueError("polygon must not self-intersect")
    return normalized


def validate(path):
    issues, groups = [], defaultdict(list)
    with path.open("r", encoding="utf-8") as handle:
        for line_no, raw in enumerate(handle, 1):
            if not raw.strip():
                continue
            prefix = f"line {line_no}: "
            try:
                item = json.loads(raw)
                if not isinstance(item, dict) or set(item) != REQUIRED:
                    raise ValueError("record fields do not match the exact schema")
                if item["schema"] != SCHEMA or type(item["version"]) is not int or item["version"] != 1:
                    raise ValueError("unsupported schema/version")
                for key in ("case_id", "patient_group_id", "source_id", "reviewer_id", "governance_reference"):
                    if not isinstance(item[key], str) or not item[key].strip():
                        raise ValueError(f"{key} must be a non-empty string")
                if item["split"] not in SPLITS or item["complication_type"] not in TYPES:
                    raise ValueError("invalid split or complication_type")
                if item["label"] not in LABELS:
                    raise ValueError("invalid label")
                if item["source_mode"] not in {"still_image", "cine_sequence"}:
                    raise ValueError("invalid source_mode")
                if item["complication_type"] in {"perforation", "myocardial_bridge"} and item["source_mode"] != "cine_sequence":
                    raise ValueError("perforation and myocardial_bridge require Cine evidence")
                if not isinstance(item["deidentified"], bool) or item["deidentified"] is not True:
                    raise ValueError("only explicitly de-identified records are eligible")
                if not SHA256.fullmatch(item["source_sha256"]):
                    raise ValueError("source_sha256 must be 64 lowercase hexadecimal characters")
                if type(item["frame_index"]) is not int or item["frame_index"] < 0:
                    raise ValueError("frame_index must be a non-negative integer")
                if type(item["reviewed_at_epoch_ms"]) is not int or item["reviewed_at_epoch_ms"] <= 0:
                    raise ValueError("reviewed_at_epoch_ms must be a positive integer")
                if item["reviewer_discipline"] not in {"interventional_cardiology", "cardiac_imaging", "other_qualified_reviewer"}:
                    raise ValueError("invalid reviewer_discipline")
                polygons = item["polygons"]
                if not isinstance(polygons, list):
                    raise ValueError("polygons must be an array")
                if item["label"] == "present" and not polygons:
                    raise ValueError("positive labels require localized polygons")
                if item["label"] != "present" and polygons:
                    raise ValueError("absent/indeterminate labels must not contain positive polygons")
                for polygon in polygons:
                    if not isinstance(polygon, dict) or set(polygon) != {"region", "points"}:
                        raise ValueError("polygon must contain exactly region and points")
                    if polygon["region"] not in REGIONS[item["complication_type"]]:
                        raise ValueError("region is not valid for this complication type")
                    _validate_polygon(polygon["points"])
                groups[(item["case_id"], item["frame_index"])].append(item)
            except (ValueError, TypeError, KeyError, json.JSONDecodeError) as exc:
                issues.append(prefix + str(exc))

    eligible_frames, unresolved_frames = 0, 0
    patient_splits, case_splits = defaultdict(set), defaultdict(set)
    for (case_id, frame_index), rows in groups.items():
        first = rows[0]
        invariant = ("patient_group_id", "split", "complication_type", "source_id",
                     "source_sha256", "source_mode")
        if any(any(row[key] != first[key] for key in invariant) for row in rows[1:]):
            issues.append(f"case {case_id}, frame {frame_index}: inconsistent case/frame provenance")
            continue
        reviewers = [row["reviewer_id"] for row in rows]
        if len(reviewers) != len(set(reviewers)):
            issues.append(f"case {case_id}, frame {frame_index}: duplicate reviewer identity")
            continue
        labels = {row["label"] for row in rows}
        if len(rows) < 2 or len(labels) != 1 or "indeterminate" in labels:
            unresolved_frames += 1
        else:
            eligible_frames += 1
        case_splits[case_id].add(first["split"])
        if first["split"] != "excluded":
            patient_splits[first["patient_group_id"]].add(first["split"])
    for case_id, splits in case_splits.items():
        if len(splits) > 1:
            issues.append(f"case {case_id}: appears in multiple splits")
    if any(len(splits) > 1 for splits in patient_splits.values()):
        issues.append("patient-level split leakage detected")

    return {
        "schema": "coronary-ai.complication-polygon-validation-report",
        "version": 1,
        "researchOnly": True,
        "valid": not issues,
        "annotationRecordCount": sum(len(rows) for rows in groups.values()),
        "caseFrameCount": len(groups),
        "eligibleConsensusFrameCount": eligible_frames,
        "unresolvedFrameCount": unresolved_frames,
        "issues": issues,
        "maskRasterizationPerformed": False,
        "clinicalValidityEstablished": False,
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--annotations", required=True, type=Path)
    parser.add_argument("--report", required=True, type=Path)
    args = parser.parse_args()
    report = validate(args.annotations)
    args.report.parent.mkdir(parents=True, exist_ok=True)
    args.report.write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
    print(json.dumps({key: value for key, value in report.items() if key != "issues"}, indent=2))
    if not report["valid"]:
        raise SystemExit(1)


if __name__ == "__main__":
    main()
