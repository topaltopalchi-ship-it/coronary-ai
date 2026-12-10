import tempfile
import unittest
from pathlib import Path

import numpy as np
from PIL import Image

from scripts.train_stenosis import StenosisDataset, build_image_mask_pairs


class StenosisDatasetPairingTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.root = Path(self.temp.name)
        self.images = self.root / "train" / "images"
        self.masks = self.root / "train" / "masks"
        self.images.mkdir(parents=True)
        self.masks.mkdir(parents=True)

    def tearDown(self):
        self.temp.cleanup()

    def save_image(self, path, size=(12, 10)):
        path.parent.mkdir(parents=True, exist_ok=True)
        Image.fromarray(np.zeros((size[1], size[0]), dtype=np.uint8)).save(path)

    def test_recursive_case_insensitive_pairing_and_supported_formats(self):
        self.save_image(self.images / "nested" / "CaseA.JPG")
        self.save_image(self.masks / "nested" / "casea_MASK.PNG")
        pairs = build_image_mask_pairs(self.images, self.masks, "train")
        self.assertEqual(len(pairs), 1)
        self.assertEqual(pairs[0][0].name, "CaseA.JPG")
        self.assertEqual(pairs[0][1].name, "casea_MASK.PNG")

    def test_duplicate_image_stems_are_rejected(self):
        self.save_image(self.images / "CaseA.png")
        self.save_image(self.images / "nested" / "casea.jpg")
        self.save_image(self.masks / "CaseA_mask.png")
        with self.assertRaisesRegex(RuntimeError, "duplicate_images"):
            build_image_mask_pairs(self.images, self.masks, "train")

    def test_duplicate_mask_stems_are_rejected(self):
        self.save_image(self.images / "CaseA.png")
        self.save_image(self.masks / "CaseA_mask.png")
        self.save_image(self.masks / "nested" / "casea_MASK.PNG")
        with self.assertRaisesRegex(RuntimeError, "duplicate_masks"):
            build_image_mask_pairs(self.images, self.masks, "train")

    def test_missing_and_orphan_masks_are_rejected(self):
        self.save_image(self.images / "without_mask.png")
        self.save_image(self.masks / "orphan_mask.png")
        with self.assertRaisesRegex(RuntimeError, "missing_masks"):
            build_image_mask_pairs(self.images, self.masks, "train")

    def test_dataset_rejects_dimension_mismatch(self):
        self.save_image(self.images / "CaseA.png", size=(12, 10))
        self.save_image(self.masks / "CaseA_mask.png", size=(8, 8))
        dataset = StenosisDataset(self.root, "train")
        with self.assertRaisesRegex(ValueError, "dimensions differ"):
            dataset[0]


if __name__ == "__main__":
    unittest.main()
