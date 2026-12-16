import tempfile
import unittest
from pathlib import Path

from scripts.audit_external_segmentation_dataset import audit


class ExternalSegmentationAuditTests(unittest.TestCase):
    def make_dataset(self, root, images, masks):
        image_dir, mask_dir = root / "images", root / "masks"
        image_dir.mkdir()
        mask_dir.mkdir()
        for name, content in images:
            (image_dir / name).write_bytes(content)
        for name, content in masks:
            (mask_dir / name).write_bytes(content)

    def test_clean_pairs_pass(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            self.make_dataset(root, [("a.png", b"image-a"), ("b.png", b"image-b")],
                              [("a.png", b"mask-a"), ("b.png", b"mask-b")])
            result = audit(root)
            self.assertTrue(result["pairing_passed"])
            self.assertEqual(result["paired_stem_count"], 2)
            self.assertEqual(result["patient_level_split_check"], "not_assessed")

    def test_missing_mask_blocks(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            self.make_dataset(root, [("a.png", b"image-a"), ("b.png", b"image-b")],
                              [("a.png", b"mask-a")])
            result = audit(root)
            self.assertFalse(result["pairing_passed"])
            self.assertEqual(result["images_without_masks"], ["b"])

    def test_orphan_mask_blocks(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            self.make_dataset(root, [("a.png", b"image-a")],
                              [("a.png", b"mask-a"), ("extra.png", b"mask-extra")])
            result = audit(root)
            self.assertFalse(result["pairing_passed"])
            self.assertEqual(result["masks_without_images"], ["extra"])

    def test_duplicate_content_is_reported(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            self.make_dataset(root, [("a.png", b"same"), ("b.png", b"same")],
                              [("a.png", b"mask-a"), ("b.png", b"mask-b")])
            result = audit(root)
            self.assertTrue(result["pairing_passed"])
            self.assertEqual(result["duplicate_image_content_groups"], 1)


if __name__ == "__main__":
    unittest.main()
