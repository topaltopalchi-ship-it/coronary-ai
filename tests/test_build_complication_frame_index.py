import csv
import hashlib
import json
import tempfile
import unittest
from pathlib import Path

from PIL import Image

from training.build_complication_frame_index import build_frame_index
from training.validate_complication_dataset import REQUIRED, validate


class ComplicationFrameIndexTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.root = Path(self.temp.name)
        self.dataset_root = self.root / "dataset"
        self.dataset_root.mkdir()
        self.csv_path = self.root / "annotations.csv"
        self.sidecar_path = self.root / "export-manifest.json"
        self.assets_path = self.root / "assets.json"
        self.output_path = self.root / "frame-index.jsonl"
        self.output_manifest = self.root / "frame-index-manifest.json"
        self.asset_entries = []
        rows = []

        for split in ("train", "val", "test"):
            case_id = f"case-{split}"
            source_path = self.dataset_root / f"{case_id}.source"
            source_bytes = f"deidentified-source-{case_id}".encode()
            source_path.write_bytes(source_bytes)
            source_hash = hashlib.sha256(source_bytes).hexdigest()
            frame_path = self.dataset_root / f"{case_id}-frame-0.png"
            Image.new("L", (32, 24), 0).save(frame_path)
            frame_hash = hashlib.sha256(frame_path.read_bytes()).hexdigest()
            self.asset_entries.append({
                "case_id": case_id,
                "source_id": f"source-{case_id}",
                "source_sha256": source_hash,
                "source_path": source_path.name,
                "frames": [{
                    "frame_index": 0,
                    "path": frame_path.name,
                    "sha256": frame_hash,
                }],
            })
            common = {
                "case_id": case_id,
                "patient_group_id": f"patient-{split}",
                "split": split,
                "source_id": f"source-{case_id}",
                "source_sha256": source_hash,
                "source_mode": "still_image",
                "view_id": "LAO-CRA",
                "vessel_segment_id": "LAD-2",
                "complication_type": "dissection",
                "frame_indices": "0",
                "reviewer_discipline": "interventional_cardiology",
                "label": "present",
                "reviewed_at_epoch_ms": "1700000000000",
                "evidence_boxes_json": json.dumps([{
                    "frame_index": 0, "x_min": 0.1, "y_min": 0.2,
                    "x_max": 0.4, "y_max": 0.5,
                }]),
                "temporal_evidence_json": "{}",
                "rationale_code": "VISIBLE_FINDING",
                "deidentified": "true",
                "governance_reference": "IRB_APPROVAL_2026_01",
                "adjudication_json": "",
            }
            rows.extend([
                {**common, "reviewer_id": "expert-a"},
                {**common, "reviewer_id": "expert-b"},
            ])

        # A structurally valid but unresolved case must remain out of the index.
        rows.append({
            "case_id": "case-needs-second-review",
            "patient_group_id": "patient-unresolved",
            "split": "train",
            "source_id": "source-unresolved",
            "source_sha256": "b" * 64,
            "source_mode": "still_image",
            "view_id": "LAO-CRA",
            "vessel_segment_id": "LAD-2",
            "complication_type": "dissection",
            "frame_indices": "0",
            "reviewer_id": "expert-pending",
            "reviewer_discipline": "interventional_cardiology",
            "label": "indeterminate",
            "reviewed_at_epoch_ms": "1700000000000",
            "evidence_boxes_json": "[]",
            "temporal_evidence_json": "{}",
            "rationale_code": "NEEDS_REVIEW",
            "deidentified": "true",
            "governance_reference": "IRB_APPROVAL_2026_01",
            "adjudication_json": "",
        })

        with self.csv_path.open("w", newline="", encoding="utf-8") as handle:
            writer = csv.DictWriter(handle, fieldnames=sorted(REQUIRED | {"adjudication_json"}))
            writer.writeheader()
            writer.writerows(rows)

        self.assets_path.write_text(json.dumps({
            "schema": "coronary-ai.complication-frame-assets",
            "version": 1,
            "assets": self.asset_entries,
        }), encoding="utf-8")

        report = validate(self.csv_path)
        self.assertTrue(report["passed"], report["issues"])
        cases_by_split = report["complicationCaseCountsBySplit"]
        eligible = report["consensusEligibleLabelCountsByComplicationAndSplit"]
        eligible_with_excluded = {
            kind: {**values, "excluded": {"present": 0, "absent": 0}}
            for kind, values in eligible.items()
        }
        csv_bytes = self.csv_path.read_bytes()
        sidecar = {
            "manifestSchema": "coronary-ai.complication-dataset-export",
            "manifestVersion": 1,
            "annotationSchemaVersion": 1,
            "csvFileName": self.csv_path.name,
            "csvSha256": hashlib.sha256(csv_bytes).hexdigest(),
            "csvByteLength": len(csv_bytes),
            "caseCount": report["caseCount"],
            "assessmentCount": report["assessmentCount"],
            "eligibleConsensusCaseCount": report["consensusEligibleCaseCount"],
            "excludedCaseCount": report["splitCaseCounts"]["excluded"],
            "caseCountsByComplicationAndSplit": cases_by_split,
            "eligibleLabelCountsByComplicationAndSplit": eligible_with_excluded,
            "metadataOnly": True,
            "sourceImageBytesIncluded": False,
            "deidentificationIndependentlyVerified": False,
            "clinicalValidityEstablished": False,
        }
        self.sidecar_path.write_text(json.dumps(sidecar), encoding="utf-8")

    def tearDown(self):
        self.temp.cleanup()

    def test_builds_hash_verified_consensus_index_without_copying_images(self):
        result = build_frame_index(
            self.csv_path, self.sidecar_path, self.assets_path, self.dataset_root,
            self.output_path, self.output_manifest,
        )
        records = [json.loads(line) for line in self.output_path.read_text().splitlines()]
        self.assertEqual(3, result["recordCount"])
        self.assertNotIn("case-needs-second-review", {item["case_id"] for item in records})
        self.assertEqual({"train", "val", "test"}, {item["split"] for item in records})
        self.assertTrue(all(item["label"] == "present" for item in records))
        self.assertTrue(all(item["researchOnly"] for item in records))
        self.assertTrue(all(item["sourceImageBytesIncluded"] is False for item in records))
        self.assertEqual(2, len(records[0]["reviews"]))
        self.assertEqual(32, records[0]["frames"][0]["width"])
        manifest = json.loads(self.output_manifest.read_text())
        self.assertEqual(hashlib.sha256(self.output_path.read_bytes()).hexdigest(), manifest["jsonlSha256"])
        self.assertFalse(manifest["clinicalValidityEstablished"])

    def test_rejects_frame_hash_mismatch(self):
        frame = self.dataset_root / "case-train-frame-0.png"
        frame.write_bytes(frame.read_bytes() + b"tampered")
        with self.assertRaisesRegex(ValueError, "frame SHA-256 mismatch"):
            build_frame_index(
                self.csv_path, self.sidecar_path, self.assets_path, self.dataset_root,
                self.output_path, self.output_manifest,
            )
        self.assertFalse(self.output_path.exists())

    def test_rejects_output_inside_source_dataset_root(self):
        inside_jsonl = self.dataset_root / "index.jsonl"
        inside_manifest = self.dataset_root / "index-manifest.json"
        with self.assertRaisesRegex(ValueError, "outside the source dataset root"):
            build_frame_index(
                self.csv_path, self.sidecar_path, self.assets_path, self.dataset_root,
                inside_jsonl, inside_manifest,
            )
        self.assertFalse(inside_jsonl.exists())

    def test_rejects_path_traversal_in_asset_inventory(self):
        payload = json.loads(self.assets_path.read_text())
        payload["assets"][0]["frames"][0]["path"] = "../outside.png"
        self.assets_path.write_text(json.dumps(payload), encoding="utf-8")
        with self.assertRaisesRegex(ValueError, "traverse directories"):
            build_frame_index(
                self.csv_path, self.sidecar_path, self.assets_path, self.dataset_root,
                self.output_path, self.output_manifest,
            )
        self.assertFalse(self.output_path.exists())


if __name__ == "__main__":
    unittest.main()
