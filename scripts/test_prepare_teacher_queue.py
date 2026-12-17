#!/usr/bin/env python3
import json
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

from PIL import Image


SCRIPT = Path(__file__).with_name("prepare_teacher_queue.py")


class QueueValidatorTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.root = Path(self.temp.name)
        (self.root / "images").mkdir()
        (self.root / "masks").mkdir()
        Image.new("L", (16, 16), 120).save(self.root / "images" / "frame.png")
        Image.new("L", (16, 16), 255).save(self.root / "masks" / "mask.png")
        Image.new("L", (12, 16), 255).save(self.root / "masks" / "wrong-size.png")
        self.queue = self.root / "queue.jsonl"
        self.manifest = self.root / "out" / "manifest.csv"

    def tearDown(self):
        self.temp.cleanup()

    def record(self, index=1, **overrides):
        row = {
            "sample_id": f"sample-{index}",
            "study_group_id": f"random-study-group-{index}",
            "image_path": "images/frame.png",
            "mask_path": "masks/mask.png",
            "teacher_model": "test-teacher@1",
            "task": "stenosis",
            "confidence": 0.97,
            "inference_status": "success",
            "quality_passed": True,
        }
        row.update(overrides)
        return row

    def five_valid_studies(self):
        return [self.record(index=i) for i in range(1, 6)]

    def run_queue(self, rows):
        self.queue.write_text("\n".join(json.dumps(row) for row in rows), encoding="utf-8")
        return subprocess.run(
            [sys.executable, str(SCRIPT), "--queue", str(self.queue),
             "--data-root", str(self.root), "--output", str(self.manifest)],
            text=True, capture_output=True,
        )

    def test_accepts_five_independent_studies_and_writes_task_manifest(self):
        result = self.run_queue(self.five_valid_studies())
        self.assertEqual(result.returncode, 0, result.stderr + result.stdout)
        self.assertTrue(self.manifest.is_file())
        self.assertIn('"training_ready": true', result.stdout)
        self.assertIn("task,image_path,mask_path,patient_id,confidence", self.manifest.read_text())

    def test_rejects_low_confidence(self):
        rows = self.five_valid_studies()
        rows[0]["confidence"] = 0.65
        result = self.run_queue(rows)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("below confidence admission threshold", result.stdout)

    def test_rejects_path_traversal(self):
        rows = self.five_valid_studies()
        rows[0]["image_path"] = "../outside.png"
        result = self.run_queue(rows)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("escapes data-root", result.stdout)

    def test_rejects_duplicate_sample_id_without_losing_five_valid_studies(self):
        rows = self.five_valid_studies()
        rows.append(self.record(index=6, sample_id="sample-1"))
        result = self.run_queue(rows)
        self.assertEqual(result.returncode, 0, result.stderr + result.stdout)
        self.assertIn("duplicate sample_id", result.stdout)
        self.assertIn('"accepted_samples": 5', result.stdout)
        self.assertIn('"rejected_samples": 1', result.stdout)

    def test_rejects_mixed_stenosis_and_vessel_tasks(self):
        rows = self.five_valid_studies()
        rows[4]["task"] = "vessel"
        result = self.run_queue(rows)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("mixed tasks in one queue", result.stdout)

    def test_rejects_image_mask_dimension_mismatch(self):
        rows = self.five_valid_studies()
        rows[0]["mask_path"] = "masks/wrong-size.png"
        result = self.run_queue(rows)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("image/mask dimensions differ", result.stdout)


if __name__ == "__main__":
    unittest.main(verbosity=2)
