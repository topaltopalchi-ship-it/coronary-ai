#!/usr/bin/env python3
"""Run a local synthetic-data smoke test without TensorFlow or real patient data."""
import csv
import json
import subprocess
import sys
import tempfile
from pathlib import Path


def run(command):
    completed = subprocess.run(
        command, check=False, text=True, capture_output=True
    )
    if completed.returncode != 0:
        raise RuntimeError(
            f"Command failed ({completed.returncode}): {' '.join(map(str, command))}\n"
            f"STDOUT:\n{completed.stdout}\nSTDERR:\n{completed.stderr}"
        )
    return completed.stdout


def main():
    training_dir = Path(__file__).resolve().parent
    with tempfile.TemporaryDirectory(prefix="coronary-ai-synthetic-") as temp:
        root = Path(temp) / "dataset"
        run([
            sys.executable, str(training_dir / "make_synthetic_demo.py"),
            "--output-dir", str(root),
            "--patients-per-split", "2",
            "--frames-per-patient", "2",
            "--width", "128",
            "--height", "128",
        ])

        manifest = root / "coronary_manifest.csv"
        review_log = root / "mask-review.csv"
        validator_report = root / "validation.json"
        validator_stdout = run([
            sys.executable, str(training_dir / "validate_dataset.py"),
            "--manifest", str(manifest),
            "--report", str(validator_report),
        ])
        report = json.loads(validator_report.read_text(encoding="utf-8"))
        if not report.get("passed"):
            raise AssertionError(f"Dataset validator did not pass: {report}")
        if report.get("validRecords") != 12:
            raise AssertionError(f"Expected 12 records, got {report.get('validRecords')}")

        with review_log.open("r", newline="", encoding="utf-8") as handle:
            review_rows = list(csv.DictReader(handle))
        if len(review_rows) != 12:
            raise AssertionError(f"Expected 12 review rows, got {len(review_rows)}")
        if any(row.get("decision") != "accepted" for row in review_rows):
            raise AssertionError("Synthetic smoke-test review log contains non-accepted rows")

        print("PASS: synthetic dataset generation")
        print("PASS: validator accepts all 12 synthetic image/mask pairs")
        print("PASS: patient-level train/val/test separation is structurally valid")
        print("PASS: review log has one accepted decision per manifest row")
        print("PASS: no TensorFlow installation or real patient data was required")
        print("LIMIT: this does not test the desktop GUI, model training, TFLite export,")
        print("       anatomical correctness, diagnostic accuracy, or clinical validity.")


if __name__ == "__main__":
    main()
