#!/usr/bin/env python3
"""Fail-closed gate for coronary dataset training; technical checks only."""
import argparse
import json
from pathlib import Path

EXPECTED_SPLITS = {"train", "val", "test"}
REQUIRED_TOP_LEVEL = {
    "manifest", "mask_pairing", "exact_duplicate_groups",
    "near_duplicate_cross_split_pairs_hamming_le_3",
}


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--report", default="outputs/dataset_audit/dataset_audit.json")
    args = parser.parse_args()
    report_path = Path(args.report)
    if not report_path.is_file():
        raise SystemExit(f"BLOCKED: audit report not found: {report_path}")
    try:
        report = json.loads(report_path.read_text(encoding="utf-8"))
    except (OSError, UnicodeError, json.JSONDecodeError) as exc:
        raise SystemExit(f"BLOCKED: audit report is unreadable or malformed ({type(exc).__name__})")

    failures = []
    if not isinstance(report, dict):
        raise SystemExit("BLOCKED: audit report root must be a JSON object")
    missing = REQUIRED_TOP_LEVEL - set(report)
    if missing:
        failures.append(f"required audit sections missing: {sorted(missing)}")

    manifest = report.get("manifest")
    if not isinstance(manifest, dict):
        failures.append("manifest section is missing or malformed")
    elif manifest.get("patient_level_split_check") != "passed":
        failures.append(
            "patient-level split verification did not pass "
            f"(status={manifest.get('patient_level_split_check', 'missing')})"
        )

    pairing = report.get("mask_pairing")
    if not isinstance(pairing, dict) or set(pairing) != EXPECTED_SPLITS:
        failures.append("mask_pairing must contain exactly train, val, and test sections")
    else:
        for split in sorted(EXPECTED_SPLITS):
            item = pairing[split]
            if not isinstance(item, dict):
                failures.append(f"{split}: mask pairing section is malformed")
                continue
            try:
                missing_masks = int(item["images_without_matching_mask"])
                orphan_masks = int(item["masks_without_matching_image"])
                ambiguous = int(item.get("ambiguous_pair_keys", 0))
                if min(missing_masks, orphan_masks, ambiguous) < 0:
                    raise ValueError("negative count")
            except (KeyError, TypeError, ValueError):
                failures.append(f"{split}: mask pairing counts are missing or invalid")
                continue
            if missing_masks or orphan_masks or ambiguous:
                failures.append(
                    f"{split}: image/mask pairing mismatch or ambiguity "
                    f"(missing_masks={missing_masks}, orphan_masks={orphan_masks}, ambiguous_pairs={ambiguous})"
                )

    exact = report.get("exact_duplicate_groups")
    if not isinstance(exact, list):
        failures.append("exact_duplicate_groups must be a list")
    else:
        for group in exact:
            if not isinstance(group, dict) or not isinstance(group.get("splits"), list):
                failures.append("malformed exact duplicate group")
                continue
            if len(group["splits"]) < 1:
                failures.append("exact duplicate group has no valid split metadata")
                continue
            failures.append(
                "exact duplicate image group must be resolved before training "
                f"(hash_prefix={group.get('sha256_prefix', 'unknown')}, "
                f"count={group.get('count', 'unknown')}, splits={group['splits']})"
            )

    near = report.get("near_duplicate_cross_split_pairs_hamming_le_3")
    if not isinstance(near, list):
        failures.append("near_duplicate_cross_split_pairs_hamming_le_3 must be a list")
    elif near:
        failures.append(f"{len(near)} cross-split near-duplicate candidate(s) require review before training")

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
