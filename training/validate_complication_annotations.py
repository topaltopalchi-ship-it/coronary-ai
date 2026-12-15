#!/usr/bin/env python3
"""Structural validator for research-only coronary complication annotations.

One CSV row represents one case/finding annotation. Frame indices and cardiac
phases are semicolon-separated lists. This checks completeness and leakage;
it cannot verify clinical truth or image de-identification.
"""
import argparse
import csv
import json
from collections import defaultdict
from pathlib import Path

FINDINGS = {"DISSECTION", "PERFORATION", "MYOCARDIAL_BRIDGE"}
LABELS = {"PRESENT", "ABSENT", "INDETERMINATE", "NOT_ASSESSABLE"}
PHASES = {"SYSTOLE", "DIASTOLE", "UNKNOWN"}
REQUIRED = {
    "split", "case_id", "study_id", "source_id", "finding_type", "case_label",
    "view_identifier", "frame_indices", "cardiac_phases", "adequate_visualization",
    "annotator_1", "annotator_2", "adjudication_status", "protocol_version"
}
SPLITS = {"train", "val", "test"}


def _items(value):
    return [item.strip() for item in (value or "").split(";") if item.strip()]


def validate(manifest: Path):
    issues, warnings, records = [], [], []
    with manifest.open("r", newline="", encoding="utf-8-sig") as handle:
        reader = csv.DictReader(handle)
        if not reader.fieldnames or not REQUIRED.issubset(reader.fieldnames):
            missing = sorted(REQUIRED - set(reader.fieldnames or []))
            raise ValueError(f"CSV missing required columns: {missing}")
        for line, row in enumerate(reader, start=2):
            def issue(message):
                issues.append(f"line {line}: {message}")

            split = (row.get("split") or "").strip().lower()
            case_id = (row.get("case_id") or "").strip()
            study_id = (row.get("study_id") or "").strip()
            source_id = (row.get("source_id") or "").strip()
            finding = (row.get("finding_type") or "").strip().upper()
            label = (row.get("case_label") or "").strip().upper()
            view = (row.get("view_identifier") or "").strip()
            frames_raw = _items(row.get("frame_indices"))
            phases = [p.upper() for p in _items(row.get("cardiac_phases"))]
            adequate = (row.get("adequate_visualization") or "").strip().lower()
            reader1 = (row.get("annotator_1") or "").strip()
            reader2 = (row.get("annotator_2") or "").strip()
            adjudication = (row.get("adjudication_status") or "").strip().upper()
            protocol = (row.get("protocol_version") or "").strip()

            if split not in SPLITS: issue("invalid split")
            if not all((case_id, study_id, source_id, protocol)): issue("missing case/study/source/protocol identifier")
            if finding not in FINDINGS: issue("unsupported finding_type")
            if label not in LABELS: issue("unsupported case_label")
            if not view: issue("missing view_identifier")
            if adequate not in {"true", "false"}: issue("adequate_visualization must be true or false")
            if not reader1 or not reader2 or reader1 == reader2:
                issue("two distinct annotator IDs are required")
            if adjudication not in {"ADJUDICATED", "UNRESOLVED"}:
                issue("adjudication_status must be ADJUDICATED or UNRESOLVED")
            if reader1 and reader2 and adjudication != "ADJUDICATED":
                warnings.append(f"line {line}: annotation is not adjudicated")
            if label == "ABSENT" and adequate != "true":
                issue("ABSENT requires adequate_visualization=true")
            if label == "PRESENT":
                if not frames_raw: issue("PRESENT requires at least one evidence frame")
                if not source_id: issue("PRESENT requires source_id")
                if finding == "PERFORATION" and len(set(frames_raw)) < 2:
                    issue("PERFORATION requires at least two distinct Cine evidence frames")
                if finding == "MYOCARDIAL_BRIDGE":
                    if not {"SYSTOLE", "DIASTOLE"}.issubset(set(phases)):
                        issue("MYOCARDIAL_BRIDGE requires both SYSTOLE and DIASTOLE phase evidence")
            if any(not f.isdigit() for f in frames_raw):
                issue("frame_indices must contain non-negative integers")
            if len(frames_raw) != len(set(frames_raw)):
                issue("duplicate frame indices")
            if any(phase not in PHASES for phase in phases):
                issue("unsupported cardiac phase")
            records.append({
                "line": line, "split": split, "case_id": case_id,
                "study_id": study_id, "source_id": source_id,
                "finding_type": finding, "case_label": label,
                "annotator_1": reader1, "annotator_2": reader2
            })

    split_by_case = defaultdict(set)
    unique_rows = set()
    for row in records:
        split_by_case[row["case_id"]].add(row["split"])
        key = (row["case_id"], row["study_id"], row["source_id"], row["finding_type"])
        if key in unique_rows:
            issues.append(f"line {row['line']}: duplicate case/study/source/finding annotation")
        unique_rows.add(key)
    for case_id, splits in split_by_case.items():
        valid_splits = splits - {""}
        if len(valid_splits) > 1:
            issues.append(f"patient/case leakage across splits for case_id '{case_id}'")
    for split in SPLITS:
        if not any(row["split"] == split for row in records):
            warnings.append(f"split '{split}' has no annotation records")

    return {
        "researchOnly": True,
        "manifest": str(manifest.resolve()),
        "validRecords": len(records),
        "uniqueCases": len(split_by_case),
        "patientLevelSplitAudit": True,
        "clinicalTruthValidated": False,
        "issues": issues,
        "warnings": warnings,
        "passed": not issues
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--manifest", required=True, type=Path)
    parser.add_argument("--report", type=Path)
    args = parser.parse_args()
    if not args.manifest.is_file():
        parser.error("--manifest must point to an existing CSV")
    result = validate(args.manifest)
    rendered = json.dumps(result, indent=2, ensure_ascii=False)
    print(rendered)
    if args.report:
        args.report.parent.mkdir(parents=True, exist_ok=True)
        args.report.write_text(rendered + "\n", encoding="utf-8")
    raise SystemExit(0 if result["passed"] else 2)


if __name__ == "__main__":
    main()
