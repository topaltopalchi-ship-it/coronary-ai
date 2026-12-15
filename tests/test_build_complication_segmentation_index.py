import hashlib
import json
import tempfile
import unittest
from pathlib import Path

from PIL import Image

from training.build_complication_segmentation_index import build_dataset_index
from training.rasterize_complication_expert_masks import rasterize
from training.validate_complication_polygon_annotations import SCHEMA


def digest(path):
    return hashlib.sha256(Path(path).read_bytes()).hexdigest()


def row(case, patient, split, reviewer, label, polygons, source_hash):
    return {
        "schema": SCHEMA, "version": 1, "case_id": case,
        "patient_group_id": patient, "split": split,
        "complication_type": "dissection", "source_id": f"source-{case}",
        "source_sha256": source_hash, "source_mode": "still_image",
        "frame_index": 0, "reviewer_id": reviewer,
        "reviewer_discipline": "interventional_cardiology", "label": label,
        "polygons": polygons,
        "reviewed_at_epoch_ms": 1000 if reviewer == "r1" else 2000,
        "governance_reference": "IRB-APPROVAL-1", "deidentified": True,
    }


def polygon(region, offset=0.1):
    return {"region": region, "points": [
        [offset, offset], [0.8, offset], [0.7, 0.7], [offset, 0.8]
    ]}


class ComplicationSegmentationIndexTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.base = Path(self.tmp.name)
        self.root = self.base / "dataset"
        self.root.mkdir()
        self.inventory = self.base / "inventory.json"
        self.annotations = self.base / "annotations.jsonl"
        self.mask_root = self.base / "masks"
        self.mask_manifest = self.base / "mask-manifest.json"
        self.index = self.base / "train-index.jsonl"
        self.report = self.base / "report.json"
        cases = [
            ("train-positive", "patient-train-pos", "train", "present",
             [polygon("intimal_flap"), polygon("false_lumen", 0.2)]),
            ("train-negative", "patient-train-neg", "train", "absent", []),
            ("val-positive", "patient-val", "val", "present", [polygon("intimal_flap")]),
            ("test-negative", "patient-test", "test", "absent", []),
        ]
        rows, assets = [], []
        for case, patient, split, label, polygons in cases:
            source = self.root / f"{case}.dcm"
            source.write_bytes(f"synthetic-source-{case}".encode())
            frame = self.root / f"{case}.png"
            Image.new("RGB", (24, 18), (80, 90, 100)).save(frame)
            source_hash, frame_hash = digest(source), digest(frame)
            for reviewer in ("r1", "r2"):
                rows.append(row(case, patient, split, reviewer, label, polygons, source_hash))
            assets.append({
                "case_id": case, "source_id": f"source-{case}",
                "source_sha256": source_hash, "source_path": source.name,
                "frames": [{"frame_index": 0, "path": frame.name, "sha256": frame_hash}],
            })
        self.annotations.write_text(
            "".join(json.dumps(item) + "\n" for item in rows), encoding="utf-8"
        )
        self.inventory.write_text(json.dumps({
            "schema": "coronary-ai.complication-frame-assets",
            "version": 1, "assets": assets,
        }), encoding="utf-8")
        rasterize(self.annotations, self.inventory, self.root,
                  self.mask_root, self.mask_manifest)

    def tearDown(self):
        self.tmp.cleanup()

    def test_builds_region_specific_index_without_merging_reviewers(self):
        report = build_dataset_index(
            self.mask_manifest, self.inventory, self.root, self.mask_root,
            "dissection", "intimal_flap", self.index
        )
        lines = [json.loads(line) for line in self.index.read_text().splitlines()]
        self.assertEqual(6, report["sampleCount"])
        self.assertEqual(2, report["countsBySplit"]["train"]["presentMaskCount"])
        self.assertEqual(2, report["countsBySplit"]["train"]["absentMaskCount"])
        self.assertEqual(2, report["countsBySplit"]["val"]["presentMaskCount"])
        self.assertEqual(2, report["countsBySplit"]["test"]["absentMaskCount"])
        self.assertTrue(report["independentReviewerMasksPreserved"])
        self.assertTrue(all(item["region"] == "intimal_flap" for item in lines))
        self.assertEqual(2, len({item["reviewer_id"] for item in lines if item["split"] == "train"}))
        self.assertTrue(all(item["researchOnly"] for item in lines))

    def test_omits_present_cases_without_exact_region_instead_of_marking_negative(self):
        manifest = json.loads(self.mask_manifest.read_text())
        manifest["masks"] = [
            item for item in manifest["masks"]
            if not (item["case_id"] == "val-positive" and item["region"] == "intimal_flap")
        ]
        manifest["annotationRecordsRasterized"] = len(manifest["masks"])
        manifest["independentReviewerMasks"] = len(manifest["masks"])
        self.mask_manifest.write_text(json.dumps(manifest))
        report = build_dataset_index(
            self.mask_manifest, self.inventory, self.root, self.mask_root,
            "dissection", "intimal_flap", self.index
        )
        self.assertEqual(0, report["countsBySplit"]["val"]["sampleCount"])

    def test_rejects_training_split_without_both_target_labels(self):
        manifest = json.loads(self.mask_manifest.read_text())
        manifest["masks"] = [
            item for item in manifest["masks"]
            if not (item["split"] == "train" and item["label"] == "absent")
        ]
        manifest["annotationRecordsRasterized"] = len(manifest["masks"])
        manifest["independentReviewerMasks"] = len(manifest["masks"])
        self.mask_manifest.write_text(json.dumps(manifest))
        with self.assertRaisesRegex(ValueError, "both present-region and agreed-absent"):
            build_dataset_index(
                self.mask_manifest, self.inventory, self.root, self.mask_root,
                "dissection", "intimal_flap", self.index
            )

    def test_rejects_region_for_wrong_complication(self):
        with self.assertRaisesRegex(ValueError, "not valid"):
            build_dataset_index(
                self.mask_manifest, self.inventory, self.root, self.mask_root,
                "perforation", "intimal_flap", self.index
            )

    def test_rejects_output_inside_mask_root(self):
        with self.assertRaisesRegex(ValueError, "outside mask root"):
            build_dataset_index(
                self.mask_manifest, self.inventory, self.root, self.mask_root,
                "dissection", "intimal_flap", self.mask_root / "index.jsonl"
            )


if __name__ == "__main__":
    unittest.main()
