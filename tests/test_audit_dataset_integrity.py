import json
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

import numpy as np
from PIL import Image


REPO_ROOT = Path(__file__).resolve().parents[1]
AUDIT_SCRIPT = REPO_ROOT / "scripts" / "audit_dataset_integrity.py"


class DatasetAuditTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.root = Path(self.temp.name) / "dataset"
        for split in ("train", "val", "test"):
            (self.root / split / "images").mkdir(parents=True)
            (self.root / split / "masks").mkdir(parents=True)

    def tearDown(self):
        self.temp.cleanup()

    def save_gray(self, path, values=None, size=(16, 12)):
        path.parent.mkdir(parents=True, exist_ok=True)
        if values is None:
            values = np.zeros((size[1], size[0]), dtype=np.uint8)
        Image.fromarray(values).save(path)

    def run_audit(self):
        output = Path(self.temp.name) / "report"
        subprocess.run(
            [sys.executable, str(AUDIT_SCRIPT), "--data", str(self.root), "--output", str(output)],
            check=True,
            capture_output=True,
            text=True,
        )
        return json.loads((output / "dataset_audit.json").read_text(encoding="utf-8"))

    def test_case_insensitive_pairing_and_patient_leakage_are_reported(self):
        self.save_gray(self.root / "train/images/CaseA.png")
        self.save_gray(self.root / "train/masks/casea_MASK.PNG",
                       np.pad(np.ones((2, 2), dtype=np.uint8) * 255, ((0, 10), (0, 14))))
        self.save_gray(self.root / "val/images/CaseB.png")
        self.save_gray(self.root / "val/masks/CaseB_mask.png")
        manifest = self.root / "stenosis_manifest.csv"
        manifest.write_text(
            "patient_id,filename\nP-001,CaseA.png\nP-001,CaseB.png\n",
            encoding="utf-8",
        )

        report = self.run_audit()
        self.assertEqual(report["mask_pairing"]["train"]["images_without_matching_mask"], 0)
        self.assertEqual(report["mask_pairing"]["train"]["ambiguous_duplicate_stems"], 0)
        self.assertEqual(report["manifest"]["patient_ids_appearing_in_multiple_splits"], 1)
        self.assertEqual(report["manifest"]["manifest_rows_matched_to_dataset"], 2)

    def test_duplicate_mask_stems_are_explicitly_reported(self):
        self.save_gray(self.root / "train/images/CaseA.png")
        self.save_gray(self.root / "train/masks/CaseA_mask.png")
        self.save_gray(self.root / "train/masks/nested/casea_MASK.PNG")
        report = self.run_audit()
        self.assertIn("casea", report["duplicate_mask_stems"]["train"])
        self.assertEqual(report["mask_pairing"]["train"]["ambiguous_duplicate_stems"], 1)

    def test_dimension_mismatch_is_reported(self):
        self.save_gray(self.root / "train/images/CaseA.png", size=(16, 12))
        self.save_gray(self.root / "train/masks/CaseA_mask.png", size=(8, 8))
        report = self.run_audit()
        self.assertEqual(len(report["image_mask_dimension_mismatches"]), 1)


if __name__ == "__main__":
    unittest.main()
