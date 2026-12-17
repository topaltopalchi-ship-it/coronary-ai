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
        self.queue = self.root / "queue.jsonl"
        self.manifest = self.root / "out" / "manifest.csv"

    def tearDown(self):
        self.temp.cleanup()

    def record(self, **overrides):
        row = {
            "sample_id": "sample-1",
            "study_group_id": "random-study-group-a",
            "image_path": "images/frame.png",
            "mask_path": "masks/mask.png",
            "teacher_model": "test-teacher@1",
            "confidence": 0.97,
            "inference_status": "success",
            "quality_passed": True,
        }
        row.update(overrides)
        return row

    def run_queue(self, rows):
        self.queue.write_text("\n".join(json.dumps(row) for row in rows), encoding="utf-8")
        return subprocess.run(
            [sys.executable, str(SCRIPT), "--queue", str(self.queue),
             "--data-root", str(self.root), "--output", str(self.manifest)],
            text=True, capture_output=True,
        )

    def test_accepts_valid_sample_and_writes_manifest(self):
        result = self.run_queue([self.record()])
        self.assertEqual(result.returncode, 0, result.stderr + result.stdout)
        self.assertTrue(self.manifest.is_file())
        self.assertIn("training_ready", result.stdout)

    def test_rejects_low_confidence(self):
        result = self.run_queue([self.record(confidence=0.65)])
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("below confidence admission threshold", result.stdout)

    def test_rejects_path_traversal(self):
        result = self.run_queue([self.record(image_path="../outside.png")])
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("escapes data-root", result.stdout)

    def test_rejects_duplicate_sample_id(self):
        result = self.run_queue([self.record(), self.record(study_group_id="random-study-group-b")])
        self.assertEqual(result.returncode, 0, result.stderr + result.stdout)
        self.assertIn("duplicate sample_id", result.stdout)


if __name__ == "__main__":
    unittest.main(verbosity=2)
