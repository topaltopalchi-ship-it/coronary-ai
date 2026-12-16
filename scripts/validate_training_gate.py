#!/usr/bin/env python3
"""Fail-closed gate for coronary dataset training.

This gate does not delete or relabel data. It blocks training when the audit
cannot demonstrate complete patient-level separation and clean image/mask pairs.
"""
import argparse
import json
from pathlib import Path


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--report", default="outputs/dataset_audit/dataset_audit.json")
    args = parser.parse_args()
    report_path = Path(args.report)
    if not report_path.is_file():
        raise SystemExit(f"BLOCKED: audit report not found: {report_path}")

    report = json.loads(report_path.read_text(encoding="utf-8"))
    failures = []

    manifest = report.get("manifest", {})
    if manifest.get("patient_level_split_check") != "passed":
        failures.append(
            "patient-level split verification did not pass "
            f"(status={manifest.get('patient_level_split_check', 'missing')})"
        )

    for split, pairing in report.get("mask_pairing", {}).items():
        missing = int(pairing.get("images_without_matching_mask", 0))
        orphan = int(pairing.get("masks_without_matching_image", 0))
        if missing or orphan:
            failures.append(
                f"{split}: image/mask pairing mismatch "
                f"(missing_masks={missing}, orphan_masks={orphan})"
            )

    for group in report.get("exact_duplicate_groups", []):
        splits = group.get("splits", [])
        if len(splits) > 1:
            failures.append(
                "exact duplicate images cross dataset splits "
                f"(hash_prefix={group.get('sha256_prefix', 'unknown')}, splits={splits})"
            )

    near_duplicates = report.get("near_duplicate_cross_split_pairs_hamming_le_3", [])
    if near_duplicates:
        failures.append(
            f"{len(near_duplicates)} cross-split near-duplicate candidate(s) "
            "require review before training"
        )

    if failures:
        print("TRAINING_GATE=BLOCKED")
        for item in failures:
            print(f"- {item}")
        raise SystemExit(2)

    print("TRAINING_GATE=PASSED")
    print("Patient-level separation, image/mask pairing, and duplicate checks passed.")
    print("This technical gate does not validate clinical annotation quality.")


if __name__ == "__main__":
    main()
