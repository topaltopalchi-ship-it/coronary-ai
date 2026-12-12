import csv
import tempfile
import unittest
from pathlib import Path

import numpy as np
from PIL import Image

from training.validate_dataset import validate


class DatasetValidatorClassCoverageTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.root = Path(self.temp.name)
        rows = []
        for split in ("train", "val", "test"):
            image_rel = f"images/{split}.png"
            mask_rel = f"masks/{split}.png"
            (self.root / "images").mkdir(exist_ok=True)
            (self.root / "masks").mkdir(exist_ok=True)
            Image.new("L", (8, 8), 30).save(self.root / image_rel)
            mask = np.zeros((8, 8), dtype=np.uint8)
            mask[1:4, 1:4] = 2
            Image.fromarray(mask, mode="L").save(self.root / mask_rel)
            rows.append({
                "split": split,
                "patient_id": f"patient_{split}",
                "image_path": image_rel,
                "mask_path": mask_rel,
            })
        self.manifest = self.root / "manifest.csv"
        with self.manifest.open("w", newline="", encoding="utf-8") as handle:
            writer = csv.DictWriter(handle, fieldnames=["split", "patient_id", "image_path", "mask_path"])
            writer.writeheader()
            writer.writerows(rows)

    def tearDown(self):
        self.temp.cleanup()

    def test_rejects_split_with_no_vessel_pixels(self):
        result = validate(self.manifest)
        self.assertFalse(result["passed"])
        self.assertTrue(any("no vessel_lumen pixels" in issue for issue in result["issues"]))

    def test_explicitly_rejects_lesion_only_metadata(self):
        metadata = {
            "annotationSemantics": {
                "lesionOnly": True,
                "vesselMaskAvailable": False,
            }
        }
        (self.root / "dataset_metadata.json").write_text(
            __import__("json").dumps(metadata), encoding="utf-8"
        )
        result = validate(self.manifest)
        self.assertFalse(result["passed"])
        self.assertTrue(any(
            "lesion-only annotations with no vessel mask" in issue
            for issue in result["issues"]
        ))

    def test_accepts_each_split_when_vessel_pixels_exist(self):
        for split in ("train", "val", "test"):
            mask_path = self.root / "masks" / f"{split}.png"
            mask = np.asarray(Image.open(mask_path)).copy()
            mask[5:7, 5:7] = 1
            Image.fromarray(mask, mode="L").save(mask_path)
        result = validate(self.manifest)
        self.assertTrue(result["passed"], result["issues"])


if __name__ == "__main__":
    unittest.main()
