#!/usr/bin/env python3
"""Structural validator for expert-reviewed coronary complication datasets.

CSV contains one row per independent expert assessment. This validates schema,
provenance, governance flags, annotation geometry, reviewer independence,
consensus eligibility, and patient-level split isolation. It does NOT validate
clinical correctness or train a model.
"""
import argparse
import csv
import hashlib
import json
import re
from collections import defaultdict
from pathlib import Path

SPLITS = {"train", "val", "test", "excluded"}
MODES = {"still_image", "cine_sequence"}
TYPES = {"dissection", "perforation", "myocardial_bridge"}
LABELS = {"present", "absent", "indeterminate"}
DISCIPLINES = {"interventional_cardiology", "cardiac_imaging", "other_qualified_reviewer"}
SHA256 = re.compile(r"^[a-f0-9]{64}$")
CONTROLLED_CODE = re.compile(r"^[A-Z0-9_]{2,48}$")
REQUIRED = {
    "case_id", "patient_group_id", "split", "source_id", "source_sha256",
    "source_mode", "view_id", "vessel_segment_id", "complication_type",
    "frame_indices", "reviewer_id", "reviewer_discipline", "label", "temporal_evidence_json",
    "reviewed_at_epoch_ms", "evidence_boxes_json", "rationale_code",
    "deidentified", "governance_reference"
}


def _parse_frames(value):
    frames = [int(item.strip()) for item in value.split(";") if item.strip()]
    if not frames or any(frame < 0 for frame in frames) or len(frames) != len(set(frames)):
        raise ValueError("frame_indices must be unique non-negative integers")
    return frames


def _parse_temporal_evidence(value, valid_frames, complication, label):
    try:
        evidence = json.loads(value or "{}")
    except json.JSONDecodeError as exc:
        raise ValueError(f"temporal_evidence_json is invalid JSON: {exc}") from exc
    if not isinstance(evidence, dict):
        raise ValueError("temporal_evidence_json must be a JSON object")
    phase_by_frame = evidence.get("phase_by_frame", {})
    if not isinstance(phase_by_frame, dict):
        raise ValueError("phase_by_frame must be a JSON object")
    allowed_phases = {"systole", "diastole", "unknown"}
    for frame_key, phase in phase_by_frame.items():
        try:
            frame = int(frame_key)
        except (TypeError, ValueError) as exc:
            raise ValueError("phase_by_frame keys must be source frame indices") from exc
        if frame not in valid_frames or not isinstance(phase, str) or phase not in allowed_phases:
            raise ValueError("cardiac phase must reference a selected frame and use a controlled phase value")
    boolean_fields = ("extravascular_contrast_evidence", "systolic_compression_evidence", "diastolic_release_evidence")
    if any(field in evidence and not isinstance(evidence[field], bool) for field in boolean_fields):
        raise ValueError("temporal evidence flags must be booleans")
    if label == "present" and complication == "perforation" and evidence.get("extravascular_contrast_evidence") is not True:
        raise ValueError("positive perforation labels require extravascular contrast evidence")
    if label == "present" and complication == "myocardial_bridge":
        phases = set(phase_by_frame.values())
        if not {"systole", "diastole"}.issubset(phases):
            raise ValueError("positive myocardial_bridge labels require both systolic and diastolic frame labels")
        if evidence.get("systolic_compression_evidence") is not True or evidence.get("diastolic_release_evidence") is not True:
            raise ValueError("positive myocardial_bridge labels require compression and release evidence")
    return evidence


def _parse_boxes(value, valid_frames, label):
    try:
        boxes = json.loads(value or "[]")
    except json.JSONDecodeError as exc:
        raise ValueError(f"evidence_boxes_json is invalid JSON: {exc}") from exc
    if not isinstance(boxes, list):
        raise ValueError("evidence_boxes_json must be a JSON array")
    if label == "present" and not boxes:
        raise ValueError("positive labels require at least one localized evidence box")
    if label == "absent" and boxes:
        raise ValueError("absent labels must not contain positive evidence boxes")
    for box in boxes:
        if not isinstance(box, dict) or set(box) != {"frame_index", "x_min", "y_min", "x_max", "y_max"}:
            raise ValueError("each evidence box must contain frame_index and normalized x/y bounds")
        frame = box["frame_index"]
        coords = [box["x_min"], box["y_min"], box["x_max"], box["y_max"]]
        if not isinstance(frame, int) or isinstance(frame, bool) or frame not in valid_frames:
            raise ValueError("evidence box references a frame outside this case")
        if any(not isinstance(v, (int, float)) or isinstance(v, bool) for v in coords):
            raise ValueError("evidence box coordinates must be numeric")
        x1, y1, x2, y2 = coords
        if not (0 <= x1 < x2 <= 1 and 0 <= y1 < y2 <= 1):
            raise ValueError("evidence box coordinates must be normalized and have positive area")
    return boxes


def _parse_adjudication(value, valid_frames, complication):
    if not (value or "").strip():
        return None
    try:
        item = json.loads(value)
    except json.JSONDecodeError as exc:
        raise ValueError(f"adjudication_json is invalid JSON: {exc}") from exc
    required = {"adjudicator_id", "final_label", "reviewed_at_epoch_ms", "rationale_code", "evidence_boxes", "temporal_evidence"}
    if not isinstance(item, dict) or set(item) != required:
        raise ValueError("adjudication_json must contain exactly the documented adjudication fields")
    adjudicator = item["adjudicator_id"]
    label = item["final_label"]
    if not isinstance(adjudicator, str) or not adjudicator.strip():
        raise ValueError("adjudication requires a non-empty pseudonymous adjudicator_id")
    if not isinstance(label, str) or label not in LABELS:
        raise ValueError("adjudication final_label must be present, absent, or indeterminate")
    reviewed_at_value = item["reviewed_at_epoch_ms"]
    if not isinstance(reviewed_at_value, int) or isinstance(reviewed_at_value, bool) or reviewed_at_value <= 0:
        raise ValueError("adjudication reviewed_at_epoch_ms must be a positive integer")
    reviewed_at = reviewed_at_value
    rationale = item["rationale_code"]
    if not isinstance(rationale, str) or not CONTROLLED_CODE.fullmatch(rationale):
        raise ValueError("adjudication rationale_code must be a controlled uppercase code")
    boxes = _parse_boxes(json.dumps(item["evidence_boxes"]), valid_frames, label)
    temporal = _parse_temporal_evidence(json.dumps(item["temporal_evidence"]), valid_frames, complication, label)
    return {
        "adjudicator_id": adjudicator.strip(),
        "final_label": label,
        "reviewed_at_epoch_ms": reviewed_at,
        "rationale_code": rationale,
        "evidence_boxes": boxes,
        "temporal_evidence": temporal,
    }


def validate(manifest: Path):
    issues, warnings = [], []
    invalid_case_ids = set()
    cases = defaultdict(list)
    patient_splits = defaultdict(set)
    case_splits = defaultdict(set)

    with manifest.open("r", newline="", encoding="utf-8-sig") as handle:
        reader = csv.DictReader(handle)
        if not reader.fieldnames or not REQUIRED.issubset(reader.fieldnames):
            missing = sorted(REQUIRED - set(reader.fieldnames or []))
            raise ValueError(f"CSV missing required columns: {missing}")
        for line, row in enumerate(reader, start=2):
            prefix = f"line {line}: "
            case_id = None
            try:
                case_id = row["case_id"].strip()
                patient = row["patient_group_id"].strip()
                split = row["split"].strip().lower()
                source_mode = row["source_mode"].strip().lower()
                complication = row["complication_type"].strip().lower()
                label = row["label"].strip().lower()
                reviewer = row["reviewer_id"].strip()
                if not all([case_id, patient, row["source_id"].strip(), row["view_id"].strip(),
                            row["vessel_segment_id"].strip(), reviewer]):
                    raise ValueError("case, patient-group, source, view, segment, and reviewer keys are required")
                if split not in SPLITS or source_mode not in MODES or complication not in TYPES or label not in LABELS:
                    raise ValueError("invalid split, source_mode, complication_type, or label")
                if not SHA256.fullmatch(row["source_sha256"].strip()):
                    raise ValueError("source_sha256 must be 64 lowercase hexadecimal characters")
                if row["reviewer_discipline"].strip().lower() not in DISCIPLINES:
                    raise ValueError("reviewer_discipline is not an allowed qualified reviewer category")
                if not CONTROLLED_CODE.fullmatch(row["rationale_code"].strip()):
                    raise ValueError("rationale_code must be a controlled uppercase code, not free text")
                if row["deidentified"].strip().lower() != "true":
                    raise ValueError("only de-identified source assets are eligible")
                if not row["governance_reference"].strip():
                    raise ValueError("ethics approval, consent, or documented waiver reference is required")
                reviewed_at = int(row["reviewed_at_epoch_ms"])
                if reviewed_at <= 0:
                    raise ValueError("reviewed_at_epoch_ms must be positive")
                frames = _parse_frames(row["frame_indices"])
                if source_mode == "cine_sequence" and len(frames) < 2:
                    raise ValueError("Cine cases require at least two source frames")
                if complication in {"perforation", "myocardial_bridge"} and source_mode != "cine_sequence":
                    raise ValueError("perforation and myocardial_bridge cases require Cine sequences")
                temporal_evidence = _parse_temporal_evidence(
                    row["temporal_evidence_json"], set(frames), complication, label
                )
                boxes = _parse_boxes(row["evidence_boxes_json"], set(frames), label)
                adjudication = _parse_adjudication(row.get("adjudication_json", ""), set(frames), complication)
                record = {
                    "case_id": case_id, "patient_group_id": patient, "split": split,
                    "source_id": row["source_id"].strip(), "source_sha256": row["source_sha256"].strip(),
                    "source_mode": source_mode, "view_id": row["view_id"].strip(),
                    "vessel_segment_id": row["vessel_segment_id"].strip(),
                    "complication_type": complication, "frame_indices": tuple(frames),
                    "reviewer_id": reviewer, "label": label, "reviewed_at_epoch_ms": reviewed_at,
                    "evidence_boxes": boxes, "temporal_evidence": temporal_evidence,
                    "adjudication": adjudication
                }
                cases[case_id].append(record)
                case_splits[case_id].add(split)
                if split != "excluded":
                    patient_splits[patient].add(split)
            except (ValueError, TypeError, KeyError) as exc:
                issues.append(prefix + str(exc))
                if case_id:
                    invalid_case_ids.add(case_id)

    for case_id, rows in cases.items():
        first = rows[0]
        invariant_fields = (
            "patient_group_id", "split", "source_id", "source_sha256", "source_mode",
            "view_id", "vessel_segment_id", "complication_type", "frame_indices"
        )
        for row in rows[1:]:
            if any(row[key] != first[key] for key in invariant_fields):
                issues.append(f"case {case_id}: case-level source/provenance fields differ between reviewer rows")
                invalid_case_ids.add(case_id)
                break
        reviewers = [row["reviewer_id"] for row in rows]
        if len(reviewers) != len(set(reviewers)):
            issues.append(f"case {case_id}: duplicate reviewer identity")
            invalid_case_ids.add(case_id)
        labels = {row["label"] for row in rows}
        adjudications = [row["adjudication"] for row in rows]
        if any(item != adjudications[0] for item in adjudications[1:]):
            issues.append(f"case {case_id}: adjudication record differs between reviewer rows")
            invalid_case_ids.add(case_id)
        adjudication = adjudications[0]
        if adjudication is not None:
            if len(rows) < 2:
                issues.append(f"case {case_id}: adjudication requires at least two independent initial reviews")
                invalid_case_ids.add(case_id)
            if adjudication["adjudicator_id"] in reviewers:
                issues.append(f"case {case_id}: adjudicator must be independent of initial reviewers")
                invalid_case_ids.add(case_id)
            if adjudication["reviewed_at_epoch_ms"] <= max(row["reviewed_at_epoch_ms"] for row in rows):
                issues.append(f"case {case_id}: adjudication must occur after all initial expert assessments")
                invalid_case_ids.add(case_id)
            if len(labels) < 2:
                issues.append(f"case {case_id}: adjudication is only valid when initial reviewers disagree")
                invalid_case_ids.add(case_id)
        if len(rows) < 2:
            warnings.append(f"case {case_id}: second independent review required")
        elif len(labels) > 1 and adjudication is None:
            warnings.append(f"case {case_id}: reviewer disagreement requires adjudication")
        elif labels == {"indeterminate"} and adjudication is None:
            warnings.append(f"case {case_id}: unanimous indeterminate label is not a training target")

    for case_id, splits in case_splits.items():
        if len(splits) > 1:
            issues.append(f"case {case_id}: appears in multiple dataset splits")
            invalid_case_ids.add(case_id)

    leaked_patients = {patient for patient, splits in patient_splits.items() if len(splits) > 1}
    if leaked_patients:
        # Do not echo pseudonymous subject keys into CI logs or exported reports.
        issues.append("patient-level leakage across dataset splits detected for one or more pseudonymous subject groups")
        for case_id, rows in cases.items():
            if rows[0]["patient_group_id"] in leaked_patients:
                invalid_case_ids.add(case_id)

    eligible = 0
    consensus_outcomes = defaultdict(int)
    eligible_by_type_split = {
        complication: {split: 0 for split in ("train", "val", "test")}
        for complication in sorted(TYPES)
    }
    eligible_labels_by_type_split = {
        complication: {
            split: {label: 0 for label in ("present", "absent")}
            for split in ("train", "val", "test")
        }
        for complication in sorted(TYPES)
    }

    for case_id, rows in cases.items():
        labels = {row["label"] for row in rows}
        adjudications = [row["adjudication"] for row in rows]
        adjudication = adjudications[0]
        reviewers = [row["reviewer_id"] for row in rows]
        independent_reviews = len(rows) >= 2 and len(set(reviewers)) == len(rows)
        same_adjudication = all(item == adjudication for item in adjudications)
        chronology_valid = (
            adjudication is None
            or adjudication["reviewed_at_epoch_ms"] > max(row["reviewed_at_epoch_ms"] for row in rows)
        )
        adjudicator_independent = (
            adjudication is None or adjudication["adjudicator_id"] not in set(reviewers)
        )
        disagreement = len(labels) > 1
        adjudication_valid = (
            adjudication is not None
            and independent_reviews
            and same_adjudication
            and chronology_valid
            and adjudicator_independent
            and disagreement
            and case_id not in invalid_case_ids
        )
        case_structurally_valid = (
            case_id not in invalid_case_ids
            and independent_reviews
            and same_adjudication
            and chronology_valid
            and adjudicator_independent
        )

        if adjudication is not None:
            if adjudication_valid:
                outcome = adjudication["final_label"]
                consensus_outcomes[f"adjudicated_{outcome}"] += 1
                if outcome in {"present", "absent"} and case_structurally_valid:
                    eligible += 1
                    complication = rows[0]["complication_type"]
                    split = rows[0]["split"]
                    if split in ("train", "val", "test"):
                        eligible_by_type_split[complication][split] += 1
                        eligible_labels_by_type_split[complication][split][outcome] += 1
            else:
                consensus_outcomes["invalid_or_unresolved_adjudication"] += 1
        elif case_structurally_valid and not disagreement and labels <= {"present", "absent"}:
            outcome = next(iter(labels))
            consensus_outcomes[f"consensus_confirmed_{outcome}"] += 1
            eligible += 1
            complication = rows[0]["complication_type"]
            split = rows[0]["split"]
            if split in ("train", "val", "test"):
                eligible_by_type_split[complication][split] += 1
                eligible_labels_by_type_split[complication][split][outcome] += 1
        elif len(rows) < 2:
            consensus_outcomes["needs_second_review"] += 1
        elif disagreement:
            consensus_outcomes["adjudication_required"] += 1
        else:
            consensus_outcomes["indeterminate"] += 1

    split_counts = {split: sum(1 for rows in cases.values() if rows[0]["split"] == split)
                    for split in ("train", "val", "test", "excluded")}
    complication_counts = {
        complication: {
            split: sum(1 for rows in cases.values()
                       if rows[0]["complication_type"] == complication and rows[0]["split"] == split)
            for split in ("train", "val", "test", "excluded")
        }
        for complication in sorted(TYPES)
    }
    label_assessment_counts = {
        label: sum(1 for rows in cases.values() for row in rows if row["label"] == label)
        for label in sorted(LABELS)
    }
    source_mode_case_counts = {
        mode: sum(1 for rows in cases.values() if rows[0]["source_mode"] == mode)
        for mode in sorted(MODES)
    }
    for split in ("train", "val", "test"):
        if split_counts[split] == 0:
            issues.append(f"required split '{split}' has no cases")

    return {
        "researchOnly": True,
        "passed": not issues,
        "caseCount": len(cases),
        "assessmentCount": sum(len(rows) for rows in cases.values()),
        "consensusEligibleCaseCount": eligible,
        "consensusOutcomeCounts": dict(sorted(consensus_outcomes.items())),
        "splitCaseCounts": split_counts,
        "complicationCaseCountsBySplit": complication_counts,
        "consensusEligibleCaseCountsByComplicationAndSplit": eligible_by_type_split,
        "consensusEligibleLabelCountsByComplicationAndSplit": eligible_labels_by_type_split,
        "assessmentLabelCounts": label_assessment_counts,
        "sourceModeCaseCounts": source_mode_case_counts,
        "issues": issues,
        "warnings": warnings,
        "clinicalValidityEstablished": False
    }



def validate_export_manifest(csv_path, sidecar_path, structural_report=None):
    """Verify a versioned Android export sidecar against the exact CSV bytes."""
    issues = []
    csv_path = Path(csv_path)
    sidecar_path = Path(sidecar_path)
    try:
        sidecar = json.loads(sidecar_path.read_text(encoding="utf-8"))
    except (OSError, UnicodeError, json.JSONDecodeError) as exc:
        return {"passed": False, "issues": [f"export sidecar cannot be read: {exc}"]}

    if not isinstance(sidecar, dict):
        return {"passed": False, "issues": ["export sidecar must be a JSON object"]}

    allowed_fields = {
        "manifestSchema", "manifestVersion", "annotationSchemaVersion",
        "csvFileName", "csvSha256", "csvByteLength", "caseCount",
        "assessmentCount", "eligibleConsensusCaseCount", "excludedCaseCount",
        "caseCountsByComplicationAndSplit", "eligibleLabelCountsByComplicationAndSplit",
        "metadataOnly", "sourceImageBytesIncluded",
        "deidentificationIndependentlyVerified", "clinicalValidityEstablished",
    }
    unexpected_fields = set(sidecar) - allowed_fields
    if unexpected_fields:
        issues.append("export sidecar contains unsupported fields; possible unapproved metadata")

    if sidecar.get("manifestSchema") != "coronary-ai.complication-dataset-export":
        issues.append("unsupported export sidecar schema")
    if type(sidecar.get("manifestVersion")) is not int or sidecar.get("manifestVersion") != 1:
        issues.append("unsupported export sidecar manifestVersion")
    if type(sidecar.get("annotationSchemaVersion")) is not int or sidecar.get("annotationSchemaVersion") != 1:
        issues.append("unsupported annotationSchemaVersion")
    if sidecar.get("csvFileName") != csv_path.name:
        issues.append("export sidecar CSV filename does not match the supplied CSV")
    if sidecar.get("metadataOnly") is not True:
        issues.append("export sidecar must declare metadataOnly=true")
    if sidecar.get("sourceImageBytesIncluded") is not False:
        issues.append("export sidecar must declare sourceImageBytesIncluded=false")
    if sidecar.get("deidentificationIndependentlyVerified") is not False:
        issues.append("export sidecar must not claim independent de-identification verification")
    if sidecar.get("clinicalValidityEstablished") is not False:
        issues.append("export sidecar must not claim clinical validity")

    try:
        csv_bytes = csv_path.read_bytes()
    except OSError as exc:
        return {"passed": False, "issues": issues + [f"CSV file cannot be read: {exc}"]}

    expected_hash = hashlib.sha256(csv_bytes).hexdigest()
    declared_hash = sidecar.get("csvSha256")
    if not isinstance(declared_hash, str) or not SHA256.fullmatch(declared_hash):
        issues.append("export sidecar csvSha256 must be 64 lowercase hexadecimal characters")
    elif declared_hash != expected_hash:
        issues.append("CSV SHA-256 does not match export sidecar")

    declared_length = sidecar.get("csvByteLength")
    if type(declared_length) is not int or declared_length != len(csv_bytes):
        issues.append("CSV byte length does not match export sidecar")

    for field in ("caseCount", "assessmentCount", "eligibleConsensusCaseCount", "excludedCaseCount"):
        value = sidecar.get(field)
        if type(value) is not int or value < 0:
            issues.append(f"export sidecar {field} must be a non-negative integer")

    if structural_report is not None:
        expected_counts = {
            "caseCount": structural_report.get("caseCount"),
            "assessmentCount": structural_report.get("assessmentCount"),
            "eligibleConsensusCaseCount": structural_report.get("consensusEligibleCaseCount"),
            "excludedCaseCount": structural_report.get("splitCaseCounts", {}).get("excluded"),
        }
        for field, expected in expected_counts.items():
            if expected is not None and sidecar.get(field) != expected:
                issues.append(f"export sidecar {field} does not match the structural CSV report")

        split_token_map = {"train": "train", "val": "val", "test": "test", "excluded": "excluded"}
        case_counts = sidecar.get("caseCountsByComplicationAndSplit")
        eligible_counts = sidecar.get("eligibleLabelCountsByComplicationAndSplit")
        report_case_counts = structural_report.get("complicationCaseCountsBySplit", {})
        report_eligible_counts = structural_report.get("consensusEligibleLabelCountsByComplicationAndSplit", {})
        if not isinstance(case_counts, dict) or set(case_counts) != TYPES:
            issues.append("export sidecar case-count complication keys do not match the supported schema")
        if not isinstance(eligible_counts, dict) or set(eligible_counts) != TYPES:
            issues.append("export sidecar eligible-label complication keys do not match the supported schema")
        for complication in sorted(TYPES):
            sidecar_case_row = case_counts.get(complication) if isinstance(case_counts, dict) else None
            sidecar_eligible_row = eligible_counts.get(complication) if isinstance(eligible_counts, dict) else None
            report_case_row = report_case_counts.get(complication, {})
            report_eligible_row = report_eligible_counts.get(complication, {})
            if not isinstance(sidecar_case_row, dict) or not isinstance(sidecar_eligible_row, dict):
                issues.append(f"export sidecar aggregate rows are missing for {complication}")
                continue
            expected_splits = {"train", "val", "test", "excluded"}
            if set(sidecar_case_row) != expected_splits:
                issues.append(f"export sidecar case-count split keys are invalid for {complication}")
            if set(sidecar_eligible_row) != expected_splits:
                issues.append(f"export sidecar eligible-label split keys are invalid for {complication}")
            for split in ("train", "val", "test", "excluded"):
                declared_case_count = sidecar_case_row.get(split)
                if type(declared_case_count) is not int or declared_case_count < 0:
                    issues.append(f"export sidecar case count is invalid for {complication}/{split}")
                elif report_case_row.get(split) is not None and declared_case_count != report_case_row[split]:
                    issues.append(f"export sidecar case count does not match CSV report for {complication}/{split}")
                declared_labels = sidecar_eligible_row.get(split)
                if not isinstance(declared_labels, dict):
                    issues.append(f"export sidecar eligible-label counts are missing for {complication}/{split}")
                    continue
                if set(declared_labels) != {"present", "absent"}:
                    issues.append(f"export sidecar label keys are invalid for {complication}/{split}")
                report_labels = report_eligible_row.get(split, {})
                for label in ("present", "absent"):
                    declared_label_count = declared_labels.get(label)
                    if type(declared_label_count) is not int or declared_label_count < 0:
                        issues.append(f"export sidecar eligible-label count is invalid for {complication}/{split}/{label}")
                    elif report_labels.get(label) is not None and declared_label_count != report_labels[label]:
                        issues.append(f"export sidecar eligible-label count does not match CSV report for {complication}/{split}/{label}")

    return {
        "passed": not issues,
        "schema": sidecar.get("manifestSchema"),
        "manifestVersion": sidecar.get("manifestVersion"),
        "csvByteLength": len(csv_bytes),
        "csvSha256": expected_hash,
        "issues": issues,
        "clinicalValidityEstablished": False
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--manifest", type=Path, required=True)
    parser.add_argument("--report", type=Path)
    parser.add_argument("--export-manifest", type=Path,
                        help="Optional versioned Android export sidecar JSON to verify against --manifest")
    args = parser.parse_args()
    result = validate(args.manifest)
    if args.export_manifest:
        sidecar_result = validate_export_manifest(args.manifest, args.export_manifest, result)
        result["exportManifestValidation"] = sidecar_result
        if not sidecar_result["passed"]:
            result["passed"] = False
            result["issues"].extend(sidecar_result["issues"])
    rendered = json.dumps(result, indent=2)
    print(rendered)
    if args.report:
        args.report.parent.mkdir(parents=True, exist_ok=True)
        args.report.write_text(rendered + "\n", encoding="utf-8")
    if not result["passed"]:
        raise SystemExit(1)


if __name__ == "__main__":
    main()
