import json
import tempfile
import unittest
from pathlib import Path

from PIL import Image

from training.audit_arcade_pairing import audit


class ArcadePairingAuditTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.root = Path(self.temp.name)

    def tearDown(self):
        self.temp.cleanup()

    def write_coco(self, name, files, category):
        path = self.root / name
        payload = {
            "images": [{"id": i + 1, "file_name": file_name, "width": 8, "height": 8}
                       for i, file_name in enumerate(files)],
            "categories": [{"id": category, "name": f"class_{category}"}],
            "annotations": [{"id": i + 1, "image_id": i + 1, "category_id": category}
                            for i in range(len(files))],
        }
        path.write_text(json.dumps(payload), encoding="utf-8")
        return path

    def test_partial_filename_overlap_is_not_pairable(self):
        syntax = self.write_coco("syntax.json", ["a.png", "b.png"], 4)
        stenosis = self.write_coco("stenosis.json", ["a.png", "c.png"], 26)
        result = audit(syntax, stenosis)
        self.assertEqual(result["matching"]["sharedFileNames"], 1)
        self.assertFalse(result["matching"]["fileNameSetsMatch"])
        self.assertFalse(result["trainingAuthorized"])

    def test_zero_overlap_is_reported_without_claiming_pairing(self):
        syntax = self.write_coco("syntax.json", ["a.png"], 4)
        stenosis = self.write_coco("stenosis.json", ["z.png"], 26)
        result = audit(syntax, stenosis)
        self.assertEqual(result["matching"]["sharedFileNames"], 0)
        self.assertFalse(result["matching"]["fileNameSetsMatch"])

    def test_pixel_identity_is_diagnostic_not_pairing_authorization(self):
        syntax = self.write_coco("syntax.json", ["a.png"], 4)
        stenosis = self.write_coco("stenosis.json", ["a.png"], 26)
        self.assertTrue(audit(syntax, stenosis)["matching"]["fileNameSetsMatch"])
        left, right = self.root / "left", self.root / "right"
        left.mkdir()
        right.mkdir()
        Image.new("RGB", (8, 8), (1, 2, 3)).save(left / "a.png")
        Image.new("RGB", (8, 8), (1, 2, 3)).save(right / "a.png")
        good = audit(syntax, stenosis, left, right)
        self.assertTrue(good["matching"]["allSharedFilesPixelIdentical"])
        self.assertFalse(good["datasetRelationship"]["pairingAuthorized"])
        self.assertEqual(good["matching"]["pixelStatusCounts"], {"IDENTICAL_PIXELS": 1})
        Image.new("RGB", (8, 8), (9, 2, 3)).save(right / "a.png")
        bad = audit(syntax, stenosis, left, right)
        self.assertFalse(bad["matching"]["allSharedFilesPixelIdentical"])
        self.assertFalse(bad["datasetRelationship"]["pairingAuthorized"])
        self.assertEqual(bad["matching"]["pixelDifferencePairs"], 1)
        self.assertEqual(bad["matching"]["pixelStatusCounts"], {"PIXELS_DIFFER": 1})

    def test_rejects_duplicate_image_ids(self):
        syntax = self.write_coco("syntax.json", ["a.png", "b.png"], 4)
        payload = json.loads(syntax.read_text(encoding="utf-8"))
        payload["images"][1]["id"] = payload["images"][0]["id"]
        syntax.write_text(json.dumps(payload), encoding="utf-8")
        stenosis = self.write_coco("stenosis.json", ["a.png"], 26)
        with self.assertRaisesRegex(ValueError, "duplicate COCO image id"):
            audit(syntax, stenosis)

    def test_rejects_annotations_with_unknown_category_ids(self):
        syntax = self.write_coco("syntax.json", ["a.png"], 4)
        payload = json.loads(syntax.read_text(encoding="utf-8"))
        payload["annotations"][0]["category_id"] = 999
        syntax.write_text(json.dumps(payload), encoding="utf-8")
        stenosis = self.write_coco("stenosis.json", ["a.png"], 26)
        with self.assertRaisesRegex(ValueError, "unknown category_id"):
            audit(syntax, stenosis)

    def test_rejects_duplicate_category_ids(self):
        syntax = self.write_coco("syntax.json", ["a.png"], 4)
        payload = json.loads(syntax.read_text(encoding="utf-8"))
        payload["categories"].append({"id": 4, "name": "duplicate"})
        syntax.write_text(json.dumps(payload), encoding="utf-8")
        stenosis = self.write_coco("stenosis.json", ["a.png"], 26)
        with self.assertRaisesRegex(ValueError, "duplicate COCO category id"):
            audit(syntax, stenosis)

    def test_duplicate_annotation_ids_are_reported_not_silently_accepted(self):
        syntax = self.write_coco("syntax.json", ["a.png", "b.png"], 4)
        payload = json.loads(syntax.read_text(encoding="utf-8"))
        payload["annotations"][1]["id"] = payload["annotations"][0]["id"]
        syntax.write_text(json.dumps(payload), encoding="utf-8")
        stenosis = self.write_coco("stenosis.json", ["a.png", "b.png"], 26)
        result = audit(syntax, stenosis)
        self.assertFalse(result["dataIntegrity"]["annotationIdsUnique"])
        self.assertTrue(result["dataIntegrity"]["requiresDatasetOwnerClarification"])
        self.assertEqual(result["syntax"]["integrity"]["duplicateAnnotationIdCount"], 1)
        self.assertFalse(result["trainingAuthorized"])


if __name__ == "__main__":
    unittest.main()
