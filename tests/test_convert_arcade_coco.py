import csv
import json
import tempfile
import unittest
from pathlib import Path

import numpy as np
from PIL import Image

from training.convert_arcade_coco import convert


class ArcadeCocoConverterTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.root = Path(self.temp.name)
        self.images = self.root / "images"
        self.images.mkdir()
        Image.new("L", (16, 16), 40).save(self.images / "frame1.png")
        self.coco = self.root / "train.json"
        self.patient_map = self.root / "patients.csv"
        self.output = self.root / "out"

    def tearDown(self):
        self.temp.cleanup()

    def write_inputs(self, annotations=None):
        payload = {
            "images": [{"id": 1, "file_name": "frame1.png", "width": 16, "height": 16}],
            "categories": [{"id": i, "name": f"class_{i}"} for i in range(1, 27)],
            "annotations": annotations if annotations is not None else [
                {"id": 1, "image_id": 1, "category_id": 1,
                 "segmentation": [[1, 1, 10, 1, 10, 10, 1, 10]], "iscrowd": 0},
                {"id": 2, "image_id": 1, "category_id": 26,
                 "segmentation": [[5, 5, 13, 5, 13, 13, 5, 13]], "iscrowd": 0},
            ],
        }
        self.coco.write_text(json.dumps(payload), encoding="utf-8")
        with self.patient_map.open("w", newline="", encoding="utf-8") as handle:
            writer = csv.DictWriter(handle, fieldnames=["file_name", "patient_id"])
            writer.writeheader()
            writer.writerow({"file_name": "frame1.png", "patient_id": "P001"})

    def test_maps_vessel_and_lesion_to_three_classes_and_lesion_wins_overlap(self):
        self.write_inputs()
        convert(self.coco, self.images, self.output, self.patient_map, "train")
        mask = np.asarray(Image.open(self.output / "masks/train/frame1.png"))
        self.assertEqual(int(mask[2, 2]), 1)
        self.assertEqual(int(mask[7, 7]), 2)
        self.assertEqual(int(mask[12, 12]), 2)
        self.assertEqual(int(mask[15, 15]), 0)
        self.assertTrue((self.output / "images/train/frame1.png").is_file())
        with (self.output / "coronary_manifest.csv").open(encoding="utf-8") as handle:
            row = next(csv.DictReader(handle))
        self.assertEqual(row["patient_id"], "P001")
        self.assertEqual(row["split"], "train")

    def test_unannotated_image_gets_background_mask(self):
        self.write_inputs(annotations=[])
        convert(self.coco, self.images, self.output, self.patient_map, "val")
        mask = np.asarray(Image.open(self.output / "masks/val/frame1.png"))
        self.assertEqual(set(np.unique(mask).tolist()), {0})

    def test_patient_mapping_is_mandatory_and_complete(self):
        self.write_inputs()
        self.patient_map.write_text("file_name,patient_id\nframe1.png,\n", encoding="utf-8")
        with self.assertRaisesRegex(ValueError, "patient_id are required"):
            convert(self.coco, self.images, self.output, self.patient_map, "train")

    def test_rejects_rle_and_crowd_annotations(self):
        self.write_inputs(annotations=[
            {"id": 1, "image_id": 1, "category_id": 26,
             "segmentation": {"counts": "abc", "size": [16, 16]}, "iscrowd": 1}
        ])
        with self.assertRaisesRegex(ValueError, "crowd/RLE"):
            convert(self.coco, self.images, self.output, self.patient_map, "train")

    def test_rejects_unknown_category_layout(self):
        self.write_inputs()
        payload = json.loads(self.coco.read_text(encoding="utf-8"))
        payload["categories"] = payload["categories"][:-1]
        self.coco.write_text(json.dumps(payload), encoding="utf-8")
        with self.assertRaisesRegex(ValueError, "expected IDs 1..26"):
            convert(self.coco, self.images, self.output, self.patient_map, "train")


if __name__ == "__main__":
    unittest.main()
