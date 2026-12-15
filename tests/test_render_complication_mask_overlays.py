import hashlib
import json
import tempfile
import unittest
from pathlib import Path

from PIL import Image

from training.rasterize_complication_expert_masks import rasterize
from training.render_complication_mask_overlays import render_overlays
from training.validate_complication_polygon_annotations import SCHEMA


def digest(path):
    return hashlib.sha256(Path(path).read_bytes()).hexdigest()


def annotation(reviewer, points):
    return {
        "schema": SCHEMA, "version": 1, "case_id": "case-a",
        "patient_group_id": "patient-a", "split": "train",
        "complication_type": "dissection", "source_id": "source-a",
        "source_sha256": None, "source_mode": "still_image",
        "frame_index": 0, "reviewer_id": reviewer,
        "reviewer_discipline": "interventional_cardiology", "label": "present",
        "polygons": [{"region": "intimal_flap", "points": points}],
        "reviewed_at_epoch_ms": 1000 if reviewer == "r1" else 2000,
        "governance_reference": "IRB-APPROVAL-1", "deidentified": True,
    }


class ComplicationMaskOverlayTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.base = Path(self.tmp.name)
        self.root = self.base / "dataset"
        self.root.mkdir()
        self.source = self.root / "source.dcm"
        self.source.write_bytes(b"synthetic-deidentified-source")
        self.frame = self.root / "frame.png"
        Image.new("RGB", (20, 16), (100, 100, 100)).save(self.frame)
        self.annotations = self.base / "annotations.jsonl"
        self.inventory = self.base / "inventory.json"
        self.mask_root = self.base / "masks"
        self.mask_manifest = self.base / "mask-manifest.json"
        self.output = self.base / "overlays"
        rows = [
            annotation("r1", [[0.1, 0.1], [0.5, 0.1], [0.5, 0.5], [0.1, 0.5]]),
            annotation("r2", [[0.5, 0.5], [0.9, 0.5], [0.9, 0.9], [0.5, 0.9]]),
        ]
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
                  self.mask_root, self.mask_manifest)

    def tearDown(self):
        self.tmp.cleanup()

    def test_renders_one_overlay_per_independent_expert_mask(self):
        result = render_overlays(self.mask_manifest, self.inventory, self.root,
                                 self.mask_root, self.output)
        self.assertEqual(2, result["overlayCount"])
        self.assertFalse(result["expertMasksMerged"])
        self.assertEqual(2, len({item["overlay_file"] for item in result["overlays"]}))
        for item in result["overlays"]:
            path = self.output / item["overlay_file"]
            self.assertTrue(path.is_file())
            self.assertEqual(digest(path), item["overlay_sha256"])
            self.assertTrue(item["independentMask"])

    def test_fails_closed_when_mask_checksum_is_invalid(self):
        manifest = json.loads(self.mask_manifest.read_text(encoding="utf-8"))
        record = manifest["masks"][0]
        with Image.open(self.mask_root / record["mask_file"]) as source:
            image = source.copy()
        image.putpixel((0, 0), 255)
        image.save(self.mask_root / record["mask_file"])
        with self.assertRaisesRegex(ValueError, "mask SHA-256 mismatch"):
            render_overlays(self.mask_manifest, self.inventory, self.root,
                            self.mask_root, self.output)
        self.assertFalse(self.output.exists())

    def test_rejects_output_inside_source_dataset(self):
        with self.assertRaisesRegex(ValueError, "outside source dataset"):
            render_overlays(self.mask_manifest, self.inventory, self.root,
                            self.mask_root, self.root / "overlays")


if __name__ == "__main__":
    unittest.main()
