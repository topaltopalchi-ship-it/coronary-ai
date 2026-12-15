import csv
import hashlib
import json
import tempfile
import unittest
from pathlib import Path
from zipfile import ZipFile

from training.package_complication_dataset import create_bundle
from training.validate_complication_dataset import REQUIRED, validate


class ComplicationDatasetPackagerTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.root = Path(self.temp.name)
        self.csv_path = self.root / "complication-annotations.csv"
        self.sidecar_path = self.root / "export-manifest.json"
        self.output_path = self.root / "research-bundle.zip"
        rows = []
        for split in ("train", "val", "test"):
            case_id = f"case-{split}"
            common = {
                "case_id": case_id,
                "patient_group_id": f"patient-{split}",
                "split": split,
                "source_id": f"source-{case_id}",
                "source_sha256": "a" * 64,
                "source_mode": "cine_sequence",
                "view_id": "LAO-CRA",
                "vessel_segment_id": "RCA-2",
                "complication_type": "perforation",
                "frame_indices": "10;11",
                "reviewer_discipline": "interventional_cardiology",
                "label": "present",
                "reviewed_at_epoch_ms": "1700000000000",
                "evidence_boxes_json": json.dumps([{
                    "frame_index": 10, "x_min": 0.1, "y_min": 0.2,
                    "x_max": 0.4, "y_max": 0.5
                }]),
                "temporal_evidence_json": json.dumps({
                    "phase_by_frame": {"10": "systole", "11": "diastole"},
                    "extravascular_contrast_evidence": True,
                    "systolic_compression_evidence": True,
                    "diastolic_release_evidence": True,
                }),
                "rationale_code": "VISIBLE_FINDING",
                "deidentified": "true",
                "governance_reference": "IRB_APPROVAL_2026_01",
            }
            rows.extend([
                {**common, "reviewer_id": "expert-a"},
                {**common, "reviewer_id": "expert-b"},
            ])
        with self.csv_path.open("w", newline="", encoding="utf-8") as handle:
            writer = csv.DictWriter(handle, fieldnames=sorted(REQUIRED | {"adjudication_json"}))
            writer.writeheader()
            writer.writerows(rows)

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

    def test_creates_only_allowlisted_metadata_bundle_members(self):
        index = create_bundle(self.csv_path, self.sidecar_path, self.output_path)
        self.assertTrue(self.output_path.exists())
        with ZipFile(self.output_path) as archive:
            names = set(archive.namelist())
            self.assertEqual({
                "bundle-index.json",
                "complication-annotations.csv",
                "export-manifest.json",
                "validation-report.json",
            }, names)
            bundle_index = json.loads(archive.read("bundle-index.json"))
            self.assertEqual(index, bundle_index)
            self.assertTrue(bundle_index["metadataOnly"])
            self.assertFalse(bundle_index["sourceImageBytesIncluded"])
            self.assertFalse(bundle_index["clinicalValidityEstablished"])
            for name, metadata in bundle_index["files"].items():
                payload = archive.read(name)
                self.assertEqual(metadata["byteLength"], len(payload))
                self.assertEqual(metadata["sha256"], hashlib.sha256(payload).hexdigest())
            self.assertNotIn("patient-train", archive.read("bundle-index.json").decode("utf-8"))

    def test_refuses_csv_modified_after_export(self):
        self.csv_path.write_bytes(self.csv_path.read_bytes().replace(b"case-train", b"case-xrain", 1))
        with self.assertRaisesRegex(ValueError, "CSV SHA-256 does not match"):
            create_bundle(self.csv_path, self.sidecar_path, self.output_path)
        self.assertFalse(self.output_path.exists())


if __name__ == "__main__":
    unittest.main()
