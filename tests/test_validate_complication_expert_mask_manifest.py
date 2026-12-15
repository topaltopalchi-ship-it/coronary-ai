import hashlib
import json
import tempfile
import unittest
from pathlib import Path

from PIL import Image

from training.rasterize_complication_expert_masks import rasterize
from training.validate_complication_polygon_annotations import SCHEMA
from training.validate_complication_expert_mask_manifest import validate


def digest(path):
    return hashlib.sha256(Path(path).read_bytes()).hexdigest()


def annotation(reviewer):
    return {
        "schema": SCHEMA, "version": 1, "case_id": "case-a",
        "patient_group_id": "patient-a", "split": "train",
        "complication_type": "dissection", "source_id": "source-a",
        "source_sha256": None, "source_mode": "still_image",
        "frame_index": 0, "reviewer_id": reviewer,
        "reviewer_discipline": "interventional_cardiology", "label": "present",
        "polygons": [{"region": "intimal_flap", "points":
                      [[0.1, 0.1], [0.8, 0.1], [0.7, 0.7], [0.2, 0.8]]}],
        "reviewed_at_epoch_ms": 1000 if reviewer == "r1" else 2000,
        "governance_reference": "IRB-APPROVAL-1", "deidentified": True,
    }


class ExpertMaskManifestValidatorTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.base = Path(self.tmp.name)
        self.root = self.base / "dataset"
        self.root.mkdir()
        self.source = self.root / "source.dcm"
        self.source.write_bytes(b"synthetic-deidentified-source")
        self.frame = self.root / "frame.png"
        Image.new("RGB", (20, 16), 127).save(self.frame)
        self.annotations = self.base / "annotations.jsonl"
        self.inventory = self.base / "inventory.json"
        self.mask_root = self.base / "masks"
        self.manifest_path = self.base / "mask-manifest.json"
        rows = [annotation("r1"), annotation("r2")]
        for row in rows:
            row["source_sha256"] = digest(self.source)
        self.annotations.write_text(
            "".join(json.dumps(row) + "\n" for row in rows), encoding="utf-8"
        )
        self.inventory.write_text(json.dumps({
            "schema": "coronary-ai.complication-frame-assets",
            "version": 1,
            "assets": [{
                "case_id": "case-a", "source_id": "source-a",
                "source_sha256": digest(self.source), "source_path": "source.dcm",
                "frames": [{"frame_index": 0, "path": "frame.png",
                            "sha256": digest(self.frame)}],
            }],
        }), encoding="utf-8")
        rasterize(self.annotations, self.inventory, self.root,
                  self.mask_root, self.manifest_path)

    def tearDown(self):
        self.tmp.cleanup()

    def load_manifest(self):
        return json.loads(self.manifest_path.read_text(encoding="utf-8"))

    def write_manifest(self, payload):
        self.manifest_path.write_text(json.dumps(payload), encoding="utf-8")

    def run_validator(self):
        return validate(self.manifest_path, self.inventory, self.root, self.mask_root)

    def test_valid_manifest_verifies_all_masks_and_source_frames(self):
        report = self.run_validator()
        self.assertTrue(report["valid"])
        self.assertEqual(2, report["verifiedMaskCount"])
        self.assertEqual(1, report["verifiedSourceFrameCount"])
        self.assertEqual(1, report["caseCount"])
        self.assertEqual(1, report["patientGroupCount"])
        self.assertFalse(report["expertContoursMerged"])

    def test_rejects_modified_mask_checksum(self):
        record = self.load_manifest()["masks"][0]
        with Image.open(self.mask_root / record["mask_file"]) as source:
            image = source.copy()
        image.putpixel((0, 0), 255)
        image.save(self.mask_root / record["mask_file"])
        with self.assertRaisesRegex(ValueError, "mask SHA-256 mismatch"):
            self.run_validator()

    def test_rejects_non_binary_mask_pixels_even_if_hash_is_updated(self):
        manifest = self.load_manifest()
        record = manifest["masks"][0]
        target = self.mask_root / record["mask_file"]
        with Image.open(target) as source:
            image = source.copy()
        image.putpixel((0, 0), 127)
        image.save(target)
        record["mask_sha256"] = digest(target)
        self.write_manifest(manifest)
        with self.assertRaisesRegex(ValueError, "pixel values other"):
            self.run_validator()

    def test_rejects_dimension_mismatch(self):
        manifest = self.load_manifest()
        manifest["masks"][0]["mask_width"] = 21
        self.write_manifest(manifest)
        with self.assertRaisesRegex(ValueError, "dimensions do not match source-frame"):
            self.run_validator()

    def test_rejects_path_traversal(self):
        manifest = self.load_manifest()
        manifest["masks"][0]["mask_file"] = "../outside.png"
        self.write_manifest(manifest)
        with self.assertRaisesRegex(ValueError, "traverse"):
            self.run_validator()

    def test_rejects_duplicate_mask_identity(self):
        manifest = self.load_manifest()
        duplicate = dict(manifest["masks"][0])
        duplicate["mask_file"] = manifest["masks"][1]["mask_file"]
        manifest["masks"].append(duplicate)
        manifest["annotationRecordsRasterized"] += 1
        manifest["independentReviewerMasks"] += 1
        self.write_manifest(manifest)
        with self.assertRaisesRegex(ValueError, "duplicate case/frame/reviewer/region"):
            self.run_validator()

    def test_rejects_patient_level_split_leakage(self):
        manifest = self.load_manifest()
        manifest["masks"][1]["split"] = "test"
        self.write_manifest(manifest)
        with self.assertRaisesRegex(ValueError, "patient-level split leakage"):
            self.run_validator()

    def test_rejects_source_frame_hash_mismatch(self):
        manifest = self.load_manifest()
        manifest["masks"][0]["source_frame_sha256"] = "0" * 64
        self.write_manifest(manifest)
        with self.assertRaisesRegex(ValueError, "source-frame path/hash mismatch"):
            self.run_validator()

    def test_rejects_present_mask_without_foreground(self):
        manifest = self.load_manifest()
        record = manifest["masks"][0]
        target = self.mask_root / record["mask_file"]
        Image.new("L", (20, 16), 0).save(target)
        record["mask_sha256"] = digest(target)
        self.write_manifest(manifest)
        with self.assertRaisesRegex(ValueError, "present-label mask"):
            self.run_validator()


if __name__ == "__main__":
    unittest.main()
