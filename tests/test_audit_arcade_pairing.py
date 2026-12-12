import json
import tempfile
import unittest
from pathlib import Path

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
            "images": [
                {"id": i + 1, "file_name": file_name, "width": 8, "height": 8}
                for i, file_name in enumerate(files)
            ],
            "categories": [{"id": category, "name": f"class_{category}"}],
            "annotations": [
                {"id": i + 1, "image_id": i + 1, "category_id": category}
                for i in range(len(files))
            ],
        }
        path.write_text(json.dumps(payload), encoding="utf-8")
        return path

    def test_reports_exact_filename_overlap_without_claiming_merge(self):
        syntax = self.write_coco("syntax.json", ["a.png", "b.png"], 4)
        stenosis = self.write_coco("stenosis.json", ["a.png", "c.png"], 26)
        result = audit(syntax, stenosis)
        self.assertEqual(result["matching"]["sharedFileNames"], 1)
        self.assertEqual(result["matching"]["syntaxOnly"], 1)
        self.assertEqual(result["matching"]["stenosisOnly"], 1)
        self.assertFalse(result["matching"]["canPairByExactFileName"])
        self.assertFalse(result["masksMerged"])
        self.assertFalse(result["trainingAuthorized"])

    def test_reports_zero_overlap_without_claiming_pairing(self):
        syntax = self.write_coco("syntax.json", ["a.png"], 4)
        stenosis = self.write_coco("stenosis.json", ["z.png"], 26)
        result = audit(syntax, stenosis)
        self.assertEqual(result["matching"]["sharedFileNames"], 0)
        self.assertFalse(result["matching"]["canPairByExactFileName"])
        self.assertFalse(result["trainingAuthorized"])

    def test_reports_full_pairing_when_filenames_match(self):
        syntax = self.write_coco("syntax.json", ["a.png"], 4)
        stenosis = self.write_coco("stenosis.json", ["a.png"], 26)
        result = audit(syntax, stenosis)
        self.assertTrue(result["matching"]["canPairByExactFileName"])


if __name__ == "__main__":
    unittest.main()
