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
        self.output = self.root / "out"

    def tearDown(self):
        self.temp.cleanup()

    def write_inputs(self, annotations=None):
        payload = {
            "images": [{"id": 1, "file_name": "frame1.png", "width": 16, "height": 16}],
            "categories": [{"id": i, "name": f"class_{i}"} for i in range(1, 27)],
            "annotations": annotations if annotations is not None else [
                {"id": 2, "image_id": 1, "category_id": 26,
                 "segmentation": [[5, 5, 13, 5, 13, 13, 5, 13]], "iscrowd": 0},
            ],
        }
        self.coco.write_text(json.dumps(payload), encoding="utf-8")

    def test_generates_lesion_only_mask_without_inventing_vessel_pixels(self):
        self.write_inputs()
        convert(self.coco, self.images, self.output, "train")
        mask = np.asarray(Image.open(self.output / "masks/train/frame1.png"))
        self.assertEqual(int(mask[7, 7]), 2)
        self.assertEqual(int(mask[12, 12]), 2)
        self.assertEqual(int(mask[2, 2]), 0)
        self.assertEqual(int(mask[15, 15]), 0)
        self.assertEqual(set(np.unique(mask).tolist()), {0, 2})
        self.assertTrue((self.output / "images/train/frame1.png").is_file())
        with (self.output / "coronary_manifest.csv").open(encoding="utf-8") as handle:
            row = next(csv.DictReader(handle))
        self.assertEqual(row["patient_id"], "ARCADE_IMAGE_LEVEL_train_1")
        self.assertEqual(row["split"], "train")
        metadata = json.loads((self.output / "dataset_metadata.json").read_text())
        self.assertFalse(metadata["patientLevelLeakageAudited"])
        self.assertEqual(metadata["splitUnit"], "image")
        self.assertTrue(metadata["annotationSemantics"]["lesionOnly"])
        self.assertFalse(metadata["annotationSemantics"]["vesselMaskAvailable"])

    def test_rejects_syntax_anatomy_categories_in_stenosis_annotations(self):
        self.write_inputs(annotations=[
            {"id": 1, "image_id": 1, "category_id": 1,
             "segmentation": [[1, 1, 10, 1, 10, 10]], "iscrowd": 0},
        ])
        with self.assertRaisesRegex(ValueError, "must use category_id 26 only"):
            convert(self.coco, self.images, self.output, "train")
        self.assertFalse(self.output.exists())

    def test_unannotated_image_gets_background_mask(self):
        self.write_inputs(annotations=[])
        convert(self.coco, self.images, self.output, "val")
        mask = np.asarray(Image.open(self.output / "masks/val/frame1.png"))
        self.assertEqual(set(np.unique(mask).tolist()), {0})

    def test_prevalidates_all_polygons_before_writing_any_output(self):
        self.write_inputs(annotations=[
            {"id": 1, "image_id": 1, "category_id": 26,
             "segmentation": [[1, 1, 10, 1, 10, 10]], "iscrowd": 0},
        ])
        payload = json.loads(self.coco.read_text(encoding="utf-8"))
        Image.new("L", (16, 16), 50).save(self.images / "frame2.png")
        payload["images"].append(
            {"id": 2, "file_name": "frame2.png", "width": 16, "height": 16}
        )
        payload["annotations"].append({
            "id": 2, "image_id": 2, "category_id": 26,
            "segmentation": [[1, 1, 30, 1, 10, 10]], "iscrowd": 0,
        })
        self.coco.write_text(json.dumps(payload), encoding="utf-8")

        with self.assertRaisesRegex(ValueError, "outside image bounds"):
            convert(self.coco, self.images, self.output, "train")

        self.assertFalse(self.output.exists())

    def test_rejects_colliding_mask_output_names(self):
        self.write_inputs(annotations=[])
        Image.new("L", (16, 16), 50).save(self.images / "frame1.jpg")
        payload = json.loads(self.coco.read_text(encoding="utf-8"))
        payload["images"].append(
            {"id": 2, "file_name": "frame1.jpg", "width": 16, "height": 16}
        )
        self.coco.write_text(json.dumps(payload), encoding="utf-8")

        with self.assertRaisesRegex(ValueError, "same output path"):
            convert(self.coco, self.images, self.output, "train")

        self.assertFalse(self.output.exists())

    def test_rejects_duplicate_annotation_ids(self):
        self.write_inputs(annotations=[
            {"id": 7, "image_id": 1, "category_id": 26,
             "segmentation": [[1, 1, 10, 1, 10, 10]], "iscrowd": 0},
            {"id": 7, "image_id": 1, "category_id": 26,
             "segmentation": [[2, 2, 8, 2, 8, 8]], "iscrowd": 0},
        ])
        with self.assertRaisesRegex(ValueError, "duplicate COCO annotation id 7"):
            convert(self.coco, self.images, self.output, "train")

    def test_rejects_rle_and_crowd_annotations(self):
        self.write_inputs(annotations=[
            {"id": 1, "image_id": 1, "category_id": 26,
             "segmentation": {"counts": "abc", "size": [16, 16]}, "iscrowd": 1}
        ])
        with self.assertRaisesRegex(ValueError, "crowd/RLE"):
            convert(self.coco, self.images, self.output, "train")

    def test_rejects_unknown_category_layout(self):
        self.write_inputs()
        payload = json.loads(self.coco.read_text(encoding="utf-8"))
        payload["categories"] = payload["categories"][:-1]
        self.coco.write_text(json.dumps(payload), encoding="utf-8")
        with self.assertRaisesRegex(ValueError, "expected IDs 1..26"):
            convert(self.coco, self.images, self.output, "train")

    def test_rejects_path_traversal(self):
        self.write_inputs()
        payload = json.loads(self.coco.read_text(encoding="utf-8"))
        payload["images"][0]["file_name"] = "../outside.png"
        self.coco.write_text(json.dumps(payload), encoding="utf-8")
        with self.assertRaisesRegex(ValueError, "unsafe COCO file_name"):
            convert(self.coco, self.images, self.output, "train")


if __name__ == "__main__":
    unittest.main()
