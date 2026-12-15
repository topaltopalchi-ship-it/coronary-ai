import hashlib
import json
import tempfile
import unittest
from pathlib import Path

from PIL import Image

from training.rasterize_complication_expert_masks import rasterize
from training.validate_complication_polygon_annotations import SCHEMA


def digest(path):
    return hashlib.sha256(Path(path).read_bytes()).hexdigest()


def annotation(reviewer, points=None, label="present"):
    return {
        "schema": SCHEMA, "version": 1, "case_id": "case-a",
        "patient_group_id": "patient-a", "split": "train",
        "complication_type": "dissection", "source_id": "source-a",
        "source_sha256": None, "source_mode": "still_image",
        "frame_index": 0, "reviewer_id": reviewer,
        "reviewer_discipline": "interventional_cardiology", "label": label,
        "polygons": ([{"region": "intimal_flap", "points": points or
                       [[0.1, 0.1], [0.8, 0.1], [0.7, 0.7], [0.2, 0.8]]}]
                     if label == "present" else []),
        "reviewed_at_epoch_ms": 1000 if reviewer == "r1" else 2000,
        "governance_reference": "IRB-APPROVAL-1", "deidentified": True,
    }


class ExpertMaskRasterizerTests(unittest.TestCase):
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
        self.output = self.base / "masks"
        self.manifest = self.base / "mask-manifest.json"
        self.rows = [annotation("r1"), annotation("r2", [
            [0.15, 0.1], [0.9, 0.15], [0.75, 0.75], [0.2, 0.85]
        ])]
        for row in self.rows:
            row["source_sha256"] = digest(self.source)
        self.write_inputs()

    def tearDown(self):
        self.tmp.cleanup()

    def write_inputs(self, frame_hash=None, source_path="source.dcm"):
        self.annotations.write_text(
            "".join(json.dumps(row) + "\n" for row in self.rows), encoding="utf-8"
        )
        inventory = {
            "schema": "coronary-ai.complication-frame-assets",
            "version": 1,
            "assets": [{
                "case_id": "case-a", "source_id": "source-a",
                "source_sha256": digest(self.source), "source_path": source_path,
                "frames": [{
                    "frame_index": 0, "path": "frame.png",
                    "sha256": frame_hash or digest(self.frame),
                }],
            }],
        }
        self.inventory.write_text(json.dumps(inventory), encoding="utf-8")

    def run_rasterizer(self):
        return rasterize(self.annotations, self.inventory, self.root,
                         self.output, self.manifest)

    def test_creates_separate_masks_for_each_expert_and_preserves_provenance(self):
        result = self.run_rasterizer()
        self.assertEqual(2, result["independentReviewerMasks"])
        self.assertFalse(result["expertContoursMerged"])
        self.assertEqual(2, len(list(self.output.glob("*.png"))))
        mask_hashes = {item["mask_sha256"] for item in result["masks"]}
        self.assertEqual(2, len(mask_hashes))
        for item in result["masks"]:
            self.assertEqual(20, item["mask_width"])
            self.assertEqual(16, item["mask_height"])
            self.assertEqual(digest(self.output / item["mask_file"]), item["mask_sha256"])

    def test_rejects_frame_hash_mismatch(self):
        self.write_inputs(frame_hash="0" * 64)
        with self.assertRaisesRegex(ValueError, "frame SHA-256 mismatch"):
            self.run_rasterizer()

    def test_rejects_path_traversal(self):
        self.write_inputs(source_path="../outside.dcm")
        with self.assertRaisesRegex(ValueError, "traverse"):
            self.run_rasterizer()

    def test_disagreement_is_not_rasterized(self):
        self.rows[1]["label"] = "absent"
        self.rows[1]["polygons"] = []
        self.write_inputs()
        with self.assertRaisesRegex(ValueError, "no case/frame"):
            self.run_rasterizer()

    def test_absent_consensus_produces_independent_zero_masks(self):
        self.rows = [annotation("r1", label="absent"), annotation("r2", label="absent")]
        for row in self.rows:
            row["source_sha256"] = digest(self.source)
        self.write_inputs()
        result = self.run_rasterizer()
        self.assertEqual(2, result["independentReviewerMasks"])
        for item in result["masks"]:
            self.assertEqual("__negative__", item["region"])
            with Image.open(self.output / item["mask_file"]) as mask:
                self.assertEqual(0, mask.getbbox() is not None)


if __name__ == "__main__":
    unittest.main()
