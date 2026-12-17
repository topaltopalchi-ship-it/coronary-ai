#!/usr/bin/env python3
import csv
import json
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

import numpy as np
from PIL import Image

SCRIPT = Path(__file__).with_name("prepare_existing_stenosis_dataset.py")


class ExistingDatasetPreparationTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.root = Path(self.temp.name) / "dataset"
        for split in ("train", "val", "test"):
            (self.root / split / "images").mkdir(parents=True)
            (self.root / split / "masks").mkdir(parents=True)
        self.output = Path(self.temp.name) / "manifest.csv"

    def tearDown(self):
        self.temp.cleanup()

    def add_pair(self, split, name, seed, image_size=(32, 32), mask_size=(32, 32)):
        rng = np.random.default_rng(seed)
        image = rng.integers(0, 256, size=(image_size[1], image_size[0]), dtype=np.uint8)
        mask = np.zeros((mask_size[1], mask_size[0]), dtype=np.uint8)
        mask[4:min(20, mask.shape[0]), 5:min(22, mask.shape[1])] = 255
        Image.fromarray(image).save(self.root / split / "images" / f"{name}.png")
        Image.fromarray(mask).save(self.root / split / "masks" / f"{name}.png")

    def run_prepare(self):
        return subprocess.run(
            [sys.executable, str(SCRIPT), "--data-root", str(self.root),
             "--output", str(self.output), "--hash-distance", "0"],
            text=True, capture_output=True,
        )

    def test_creates_manifest_from_six_valid_pairs(self):
        for i, split in enumerate(("train", "train", "val", "val", "test", "test")):
            self.add_pair(split, f"frame_{i}", 100 + i)
        result = self.run_prepare()
        self.assertEqual(result.returncode, 0, result.stderr + result.stdout)
        report = json.loads(result.stdout)
        self.assertEqual(report["samples"], 6)
        self.assertEqual(report["samples_by_original_split"], {"train": 2, "val": 2, "test": 2})
        with self.output.open(newline="", encoding="utf-8") as handle:
            rows = list(csv.DictReader(handle))
        self.assertEqual(len(rows), 6)
        self.assertTrue(all(row["task"] == "stenosis" for row in rows))
        self.assertTrue(all(float(row["confidence"]) == 1.0 for row in rows))

    def test_rejects_image_mask_dimension_mismatch(self):
        self.add_pair("train", "bad", 1, image_size=(32, 32), mask_size=(30, 32))
        result = self.run_prepare()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("image/mask dimensions differ", result.stdout + result.stderr)

    def test_rejects_missing_mask(self):
        rng = np.random.default_rng(5)
        image = rng.integers(0, 256, size=(32, 32), dtype=np.uint8)
        Image.fromarray(image).save(self.root / "train" / "images" / "orphan.png")
        result = self.run_prepare()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("no same-stem mask", result.stdout + result.stderr)


if __name__ == "__main__":
    unittest.main(verbosity=2)
