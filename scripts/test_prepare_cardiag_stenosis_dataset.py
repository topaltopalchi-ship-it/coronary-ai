#!/usr/bin/env python3
"""Small synthetic tests for CARDIAG-to-Stenoz conversion."""
from __future__ import annotations

import json
import tempfile
import unittest
from pathlib import Path

import numpy as np
from PIL import Image

from prepare_cardiag_stenosis_dataset import convert


class CardiagConversionTests(unittest.TestCase):
    def test_exports_binary_masks_validity_and_center_groups(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp) / "raw"
            out = Path(temp) / "prepared"
            root.mkdir()
            for index in range(5):
                case = root / f"case_{index}"
                case.mkdir()
                image = np.full((12, 12), 80 + index, dtype=np.uint8)
                mask = np.zeros((12, 12), dtype=np.uint8)
                mask[3:6, 4:8] = 255
                uncertainty = np.zeros((12, 12), dtype=np.uint8)
                uncertainty[0:2, :] = 255
                Image.fromarray(image).save(case / "img.png")
                Image.fromarray(mask).save(case / "binary.png")
                Image.fromarray(uncertainty).save(case / "uncertainty.png")
                (case / "metadata.json").write_text(
                    json.dumps({"center_id": f"hospital-{index}"}), encoding="utf-8"
                )

            rows, report = convert(root, out)
            self.assertEqual(len(rows), 5)
            self.assertEqual(report["center_groups"], 5)
            self.assertTrue((out / "stenosis_manifest.csv").is_file())
            with Image.open(out / rows[0]["mask_path"]) as mask_img:
                self.assertEqual(mask_img.size, (12, 12))
                self.assertGreater(np.asarray(mask_img).sum(), 0)
            with Image.open(out / rows[0]["valid_mask_path"]) as valid_img:
                valid = np.asarray(valid_img)
                self.assertTrue(np.all(valid[0:2, :] == 0))
                self.assertTrue(np.all(valid[2:, :] == 255))

    def test_rejects_empty_stenosis_mask(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp) / "raw"
            out = Path(temp) / "prepared"
            root.mkdir()
            for index in range(5):
                case = root / f"case_{index}"
                case.mkdir()
                Image.fromarray(np.ones((8, 8), dtype=np.uint8)).save(case / "img.png")
                Image.fromarray(np.zeros((8, 8), dtype=np.uint8)).save(case / "binary.png")
                (case / "metadata.json").write_text(
                    json.dumps({"center_id": f"hospital-{index}"}), encoding="utf-8"
                )
            with self.assertRaisesRegex(RuntimeError, "No usable"):
                convert(root, out)


if __name__ == "__main__":
    unittest.main()
