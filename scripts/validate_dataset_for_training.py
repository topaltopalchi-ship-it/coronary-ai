import argparse
import json
import sys
from pathlib import Path


def evaluate_report(report):
    blockers = []
    warnings = []

    if not report.get("manifest", {}).get("exists"):
        blockers.append("stenosis_manifest.csv is missing.")
    manifest = report.get("manifest", {})
    if manifest.get("patient_split_check_status") != "completed_no_leakage_detected":
        blockers.append(
            "Patient-level split check is not confirmed clean "
            f"(status={manifest.get('patient_split_check_status', 'not assessed')}; "
            f"check={manifest.get('patient_level_split_check', 'not assessed')})."
        )
    for key, label in (
        ("manifest_rows_unmatched", "unmatched manifest rows"),
        ("manifest_rows_ambiguous", "ambiguous manifest rows"),
        ("patient_ids_appearing_in_multiple_splits", "patient IDs crossing dataset splits"),
    ):
        value = manifest.get(key)
        if value is None:
            blockers.append(f"Manifest audit did not report {label}.")
        elif value != 0:
            blockers.append(f"{value} {label} detected.")

    for split, pairing in report.get("mask_pairing", {}).items():
        for key, label in (
            ("images_without_matching_mask", "images without masks"),
            ("masks_without_matching_image", "orphan masks"),
            ("ambiguous_duplicate_stems", "ambiguous image/mask stems"),
        ):
            count = pairing.get(key)
            if count is None:
                blockers.append(f"{split}: audit did not report {label}.")
            elif count:
                blockers.append(f"{split}: {count} {label}.")

    for key, label in (
        ("image_file_errors", "unreadable images"),
        ("mask_file_errors", "unreadable masks"),
        ("image_mask_dimension_mismatches", "image/mask dimension mismatches"),
    ):
        entries = report.get(key)
        if entries is None:
            blockers.append(f"Audit report is missing {key}.")
        elif entries:
            blockers.append(f"{len(entries)} {label}.")

    for split, stems in report.get("duplicate_image_stems", {}).items():
        if stems:
            blockers.append(f"{split}: duplicate image filename stems detected.")
    for split, stems in report.get("duplicate_mask_stems", {}).items():
        if stems:
            blockers.append(f"{split}: duplicate mask filename stems detected.")

    cross_split_exact = [
        group for group in report.get("exact_duplicate_groups", [])
        if len(group.get("splits", [])) > 1
    ]
    if cross_split_exact:
        blockers.append(
            f"{len(cross_split_exact)} exact duplicate image groups cross dataset splits."
        )

    near_pairs = report.get("near_duplicate_cross_split_pairs_hamming_le_3")
    if near_pairs is None:
        blockers.append("Audit report is missing cross-split near-duplicate analysis.")
    elif near_pairs:
        blockers.append(
            f"{len(near_pairs)} cross-split near-duplicate candidates require manual review."
        )

    for split, quality in report.get("mask_quality_summary", {}).items():
        empty = quality.get("empty_masks")
        multi = quality.get("masks_with_more_than_two_values")
        if empty is None or multi is None:
            blockers.append(f"{split}: mask pixel-quality metrics are incomplete.")
            continue
        if empty:
            blockers.append(f"{split}: {empty} empty masks require review.")
        if multi:
            blockers.append(
                f"{split}: {multi} masks have more than two grayscale values; "
                "the current training loader thresholds every nonzero pixel as foreground."
            )

    if not report.get("split_counts"):
        blockers.append("Audit report has no dataset split counts.")

    return blockers, warnings


def main():
    parser = argparse.ArgumentParser(
        description="Fail closed when the coronary dataset is not cleared for model training."
    )
    parser.add_argument("--report", default="outputs/dataset_audit/dataset_audit.json")
    args = parser.parse_args()
    report_path = Path(args.report)
    if not report_path.is_file():
        print(f"TRAINING_BLOCKED: audit report not found: {report_path}", file=sys.stderr)
        return 2

    try:
        report = json.loads(report_path.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError) as exc:
        print(f"TRAINING_BLOCKED: cannot read audit report: {exc}", file=sys.stderr)
        return 2

    blockers, _ = evaluate_report(report)
    if blockers:
        print("TRAINING_BLOCKED: dataset did not pass the pre-training safety gate.")
        for item in blockers:
            print(f"- {item}")
        return 1

    print("TRAINING_GATE_PASSED: dataset integrity and patient-level split checks passed.")
    print("This gate does not validate clinical annotation correctness or diagnostic performance.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
