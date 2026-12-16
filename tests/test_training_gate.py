import json
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

SCRIPT = Path(__file__).resolve().parents[1] / "scripts" / "validate_training_gate.py"


class TrainingGateTests(unittest.TestCase):
    def run_gate(self, report):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "audit.json"
            path.write_text(report if isinstance(report, str) else json.dumps(report), encoding="utf-8")
            return subprocess.run(
                [sys.executable, str(SCRIPT), "--report", str(path)],
                capture_output=True, text=True, check=False,
            )

    def clean_report(self):
        clean_pairing = {"images_without_matching_mask": 0, "masks_without_matching_image": 0, "ambiguous_pair_keys": 0}
        return {
            "manifest": {"patient_level_split_check": "passed"},
            "mask_pairing": {name: dict(clean_pairing) for name in ("train", "val", "test")},
            "exact_duplicate_groups": [],
            "near_duplicate_cross_split_pairs_hamming_le_3": [],
        }

    def test_clean_report_passes(self):
        result = self.run_gate(self.clean_report())
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        self.assertIn("TRAINING_GATE=PASSED", result.stdout)

    def test_missing_patient_split_evidence_blocks(self):
        report = self.clean_report()
        report["manifest"]["patient_level_split_check"] = "not_assessed"
        result = self.run_gate(report)
        self.assertEqual(result.returncode, 2)
        self.assertIn("TRAINING_GATE=BLOCKED", result.stdout)

    def test_cross_split_exact_duplicate_blocks(self):
        report = self.clean_report()
        report["exact_duplicate_groups"] = [{"sha256_prefix": "abc", "splits": ["train", "test"]}]
        result = self.run_gate(report)
        self.assertEqual(result.returncode, 2)
        self.assertIn("exact duplicate image group must be resolved before training", result.stdout)

    def test_same_split_exact_duplicate_blocks(self):
        report = self.clean_report()
        report["exact_duplicate_groups"] = [{"sha256_prefix": "def", "count": 2, "splits": ["train"]}]
        result = self.run_gate(report)
        self.assertEqual(result.returncode, 2)
        self.assertIn("exact duplicate image group must be resolved", result.stdout)

    def test_near_duplicate_candidate_blocks_pending_review(self):
        report = self.clean_report()
        report["near_duplicate_cross_split_pairs_hamming_le_3"] = [{"left": "train/a.png", "right": "val/b.png"}]
        result = self.run_gate(report)
        self.assertEqual(result.returncode, 2)
        self.assertIn("require review before training", result.stdout)

    def test_unpaired_masks_block(self):
        report = self.clean_report()
        report["mask_pairing"]["val"]["images_without_matching_mask"] = 1
        result = self.run_gate(report)
        self.assertEqual(result.returncode, 2)
        self.assertIn("image/mask pairing mismatch", result.stdout)

    def test_missing_required_section_blocks(self):
        report = self.clean_report()
        del report["mask_pairing"]
        result = self.run_gate(report)
        self.assertEqual(result.returncode, 2)
        self.assertIn("required audit sections missing", result.stdout)

    def test_malformed_json_blocks(self):
        result = self.run_gate("{ definitely not json")
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("BLOCKED: audit report is unreadable", result.stderr)

    def test_missing_split_blocks(self):
        report = self.clean_report()
        del report["mask_pairing"]["test"]
        result = self.run_gate(report)
        self.assertEqual(result.returncode, 2)
        self.assertIn("exactly train, val, and test", result.stdout)


if __name__ == "__main__":
    unittest.main()
