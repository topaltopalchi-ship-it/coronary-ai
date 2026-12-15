import csv
import hashlib
import json
import tempfile
import unittest
from pathlib import Path

from training.validate_complication_dataset import REQUIRED, validate, validate_export_manifest


class ComplicationDatasetValidatorTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.root = Path(self.temp.name)
        self.manifest = self.root / "complications.csv"
        self.rows = []
        for split, patient, case_id in (
            ("train", "patient-train", "case-train"),
            ("val", "patient-val", "case-val"),
            ("test", "patient-test", "case-test"),
        ):
            self.rows.extend(self._case_rows(case_id, patient, split))
        self._write()

    def tearDown(self):
        self.temp.cleanup()

    def _case_rows(self, case_id, patient, split, label="present", source_mode="cine_sequence",
                   complication="perforation", frame_indices="10;11"):
        boxes = [{"frame_index": 10, "x_min": 0.1, "y_min": 0.2, "x_max": 0.4, "y_max": 0.5}] if label == "present" else []
        common = {
            "case_id": case_id,
            "patient_group_id": patient,
            "split": split,
            "source_id": f"source-{case_id}",
            "source_sha256": "a" * 64,
            "source_mode": source_mode,
            "view_id": "LAO-CRA",
            "vessel_segment_id": "RCA-2",
            "complication_type": complication,
            "frame_indices": frame_indices,
            "reviewer_discipline": "interventional_cardiology",
            "label": label,
            "reviewed_at_epoch_ms": "1700000000000",
            "evidence_boxes_json": json.dumps(boxes),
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
        return [
            {**common, "reviewer_id": "expert-a"},
            {**common, "reviewer_id": "expert-b"},
        ]

    def _write(self):
        with self.manifest.open("w", newline="", encoding="utf-8") as handle:
            writer = csv.DictWriter(handle, fieldnames=sorted(REQUIRED | {"adjudication_json"}))
            writer.writeheader()
            writer.writerows(self.rows)

    def test_accepts_well_formed_expert_reviewed_cine_manifest(self):
        result = validate(self.manifest)
        self.assertTrue(result["passed"], result["issues"])
        self.assertEqual(3, result["caseCount"])
        self.assertEqual(3, result["consensusEligibleCaseCount"])
        self.assertFalse(result["clinicalValidityEstablished"])

    def test_blocks_patient_leakage_across_splits(self):
        self.rows.extend(self._case_rows("case-extra", "patient-train", "test"))
        self._write()
        result = validate(self.manifest)
        self.assertFalse(result["passed"])
        self.assertTrue(any("patient-level leakage" in issue for issue in result["issues"]))
        self.assertEqual(2, result["consensusEligibleCaseCount"])

    def test_blocks_different_splits_for_same_case(self):
        self.rows[1]["split"] = "val"
        self._write()
        result = validate(self.manifest)
        self.assertFalse(result["passed"])
        self.assertTrue(any("multiple dataset splits" in issue for issue in result["issues"]))
        self.assertEqual(2, result["consensusEligibleCaseCount"])

    def test_requires_positive_evidence_box(self):
        self.rows[0]["evidence_boxes_json"] = "[]"
        self._write()
        result = validate(self.manifest)
        self.assertFalse(result["passed"])
        self.assertTrue(any("positive labels require" in issue for issue in result["issues"]))

    def test_rejects_out_of_range_or_unselected_frame_box(self):
        self.rows[0]["evidence_boxes_json"] = json.dumps([{
            "frame_index": 99, "x_min": -0.1, "y_min": 0.2, "x_max": 0.4, "y_max": 0.5
        }])
        self._write()
        result = validate(self.manifest)
        self.assertFalse(result["passed"])
        self.assertTrue(any("outside this case" in issue for issue in result["issues"]))

    def test_requires_cine_for_perforation_and_myocardial_bridge(self):
        self.rows[0]["source_mode"] = "still_image"
        self.rows[1]["source_mode"] = "still_image"
        self._write()
        result = validate(self.manifest)
        self.assertFalse(result["passed"])
        self.assertTrue(any("require Cine" in issue for issue in result["issues"]))

    def test_perforation_requires_extravascular_contrast_evidence(self):
        for row in self.rows:
            row["temporal_evidence_json"] = json.dumps({
                "phase_by_frame": {},
                "extravascular_contrast_evidence": False,
            })
        self._write()
        result = validate(self.manifest)
        self.assertFalse(result["passed"])
        self.assertTrue(any("extravascular contrast evidence" in issue for issue in result["issues"]))

    def test_myocardial_bridge_requires_systole_diastole_and_compression_release(self):
        self.rows = []
        self.rows.extend(self._case_rows(
            "bridge-train", "bridge-patient-train", "train",
            complication="myocardial_bridge"
        ))
        self.rows.extend(self._case_rows(
            "bridge-val", "bridge-patient-val", "val",
            complication="myocardial_bridge"
        ))
        self.rows.extend(self._case_rows(
            "bridge-test", "bridge-patient-test", "test",
            complication="myocardial_bridge"
        ))
        for row in self.rows:
            row["temporal_evidence_json"] = json.dumps({
                "phase_by_frame": {"10": "systole"},
                "systolic_compression_evidence": True,
                "diastolic_release_evidence": True,
            })
        self._write()
        result = validate(self.manifest)
        self.assertFalse(result["passed"])
        self.assertTrue(any("both systolic and diastolic" in issue for issue in result["issues"]))

    def test_rejects_not_deidentified_data_and_missing_governance(self):
        self.rows[0]["deidentified"] = "false"
        self.rows[1]["governance_reference"] = ""
        self._write()
        result = validate(self.manifest)
        self.assertFalse(result["passed"])
        self.assertTrue(any("de-identified" in issue for issue in result["issues"]))
        self.assertTrue(any("ethics approval" in issue for issue in result["issues"]))

    def test_requires_distinct_reviewers_and_reports_disagreement(self):
        self.rows[0]["reviewer_id"] = "expert-b"
        self._write()
        result = validate(self.manifest)
        self.assertFalse(result["passed"])
        self.assertTrue(any("duplicate reviewer" in issue for issue in result["issues"]))
        self.assertEqual(2, result["consensusEligibleCaseCount"])

        self.rows[0]["reviewer_id"] = "expert-a"
        self.rows[0]["label"] = "absent"
        self.rows[0]["evidence_boxes_json"] = "[]"
        self._write()
        result = validate(self.manifest)
        self.assertTrue(result["passed"], result["issues"])
        self.assertTrue(any("disagreement requires adjudication" in warning for warning in result["warnings"]))
        self.assertEqual(2, result["consensusEligibleCaseCount"])  # the two unchanged cases remain eligible

    def test_reports_class_balance_without_echoing_patient_keys(self):
        result = validate(self.manifest)
        self.assertEqual(1, result["complicationCaseCountsBySplit"]["perforation"]["train"])
        self.assertEqual(1, result["complicationCaseCountsBySplit"]["perforation"]["val"])
        self.assertEqual(1, result["complicationCaseCountsBySplit"]["perforation"]["test"])
        self.assertEqual(6, result["assessmentLabelCounts"]["present"])
        self.assertEqual(3, result["sourceModeCaseCounts"]["cine_sequence"])
        self.assertEqual(1, result["consensusEligibleCaseCountsByComplicationAndSplit"]["perforation"]["train"])
        self.assertEqual(
            {"present": 1, "absent": 0},
            result["consensusEligibleLabelCountsByComplicationAndSplit"]["perforation"]["train"]
        )

    def test_patient_leakage_report_does_not_expose_pseudonymous_key(self):
        self.rows.extend(self._case_rows("case-extra", "secret-pseudonymous-key", "train"))
        self.rows.extend(self._case_rows("case-leak", "secret-pseudonymous-key", "test"))
        self._write()
        result = validate(self.manifest)
        self.assertFalse(result["passed"])
        self.assertNotIn("secret-pseudonymous-key", json.dumps(result))
        self.assertTrue(any("patient-level leakage" in issue for issue in result["issues"]))

    def _adjudication(self, adjudicator="expert-c"):
        return json.dumps({
            "adjudicator_id": adjudicator,
            "final_label": "present",
            "reviewed_at_epoch_ms": 1700000100000,
            "rationale_code": "ADJUDICATED_FINDING",
            "evidence_boxes": [{
                "frame_index": 10, "x_min": 0.15, "y_min": 0.25,
                "x_max": 0.45, "y_max": 0.55
            }],
            "temporal_evidence": {
                "phase_by_frame": {"10": "systole", "11": "diastole"},
                "extravascular_contrast_evidence": True
            }
        })

    def test_independent_third_reviewer_adjudication_is_exported_and_training_eligible(self):
        self.rows[0]["label"] = "absent"
        self.rows[0]["evidence_boxes_json"] = "[]"
        for row in self.rows[:2]:
            row["adjudication_json"] = self._adjudication()
        self._write()
        result = validate(self.manifest)
        self.assertTrue(result["passed"], result["issues"])
        self.assertEqual(3, result["consensusEligibleCaseCount"])
        self.assertEqual(1, result["consensusOutcomeCounts"]["adjudicated_present"])
        self.assertFalse(any("disagreement requires adjudication" in warning for warning in result["warnings"]))

    def test_adjudicator_must_be_independent_and_case_must_disagree(self):
        self.rows[0]["label"] = "absent"
        self.rows[0]["evidence_boxes_json"] = "[]"
        for row in self.rows[:2]:
            row["adjudication_json"] = self._adjudication(adjudicator="expert-a")
        self._write()
        result = validate(self.manifest)
        self.assertFalse(result["passed"])
        self.assertTrue(any("adjudicator must be independent" in issue for issue in result["issues"]))

        for row in self.rows[:2]:
            row["label"] = "present"
            row["evidence_boxes_json"] = json.dumps([{
                "frame_index": 10, "x_min": 0.1, "y_min": 0.2, "x_max": 0.4, "y_max": 0.5
            }])
            row["adjudication_json"] = self._adjudication()
        self._write()
        result = validate(self.manifest)
        self.assertFalse(result["passed"])
        self.assertTrue(any("only valid when initial reviewers disagree" in issue for issue in result["issues"]))

    def test_adjudication_must_be_identical_on_each_case_assessment_row(self):
        self.rows[0]["label"] = "absent"
        self.rows[0]["evidence_boxes_json"] = "[]"
        self.rows[0]["adjudication_json"] = self._adjudication()
        self.rows[1]["adjudication_json"] = self._adjudication(adjudicator="expert-d")
        self._write()
        result = validate(self.manifest)
        self.assertFalse(result["passed"])
        self.assertTrue(any("differs between reviewer rows" in issue for issue in result["issues"]))

    def test_adjudication_must_follow_all_initial_reviews(self):
        item = json.loads(self._adjudication())
        item["reviewed_at_epoch_ms"] = 1700000000000
        for row in self.rows[:2]:
            row["label"] = "absent"
            row["evidence_boxes_json"] = "[]"
            row["adjudication_json"] = json.dumps(item)
        self._write()
        result = validate(self.manifest)
        self.assertFalse(result["passed"])
        self.assertTrue(any("must occur after all initial expert assessments" in issue for issue in result["issues"]))
        self.assertEqual(2, result["consensusEligibleCaseCount"])
        self.assertEqual(1, result["consensusOutcomeCounts"]["invalid_or_unresolved_adjudication"])

    def test_invalid_adjudicator_is_not_counted_as_training_eligible(self):
        self.rows[0]["label"] = "absent"
        self.rows[0]["evidence_boxes_json"] = "[]"
        for row in self.rows[:2]:
            row["adjudication_json"] = self._adjudication(adjudicator="expert-a")
        self._write()
        result = validate(self.manifest)
        self.assertFalse(result["passed"])
        self.assertEqual(2, result["consensusEligibleCaseCount"])
        self.assertEqual(1, result["consensusOutcomeCounts"]["invalid_or_unresolved_adjudication"])

    def test_rejects_boolean_adjudication_timestamp(self):
        item = json.loads(self._adjudication())
        item["reviewed_at_epoch_ms"] = True
        for row in self.rows[:2]:
            row["label"] = "absent"
            row["evidence_boxes_json"] = "[]"
            row["adjudication_json"] = json.dumps(item)
        self._write()
        result = validate(self.manifest)
        self.assertFalse(result["passed"])
        self.assertTrue(any("reviewed_at_epoch_ms must be a positive integer" in issue for issue in result["issues"]))

    def test_rejects_non_string_cardiac_phase_without_crashing(self):
        item = json.loads(self._adjudication())
        item["temporal_evidence"]["phase_by_frame"]["10"] = ["systole"]
        for row in self.rows[:2]:
            row["label"] = "absent"
            row["evidence_boxes_json"] = "[]"
            row["adjudication_json"] = json.dumps(item)
        self._write()
        result = validate(self.manifest)
        self.assertFalse(result["passed"])
        self.assertTrue(any("controlled phase value" in issue for issue in result["issues"]))

    def test_validates_android_export_sidecar_checksum_and_schema(self):
        csv_path = self.root / "complication-annotations.csv"
        sidecar_path = self.root / "export-manifest.json"
        payload = b"case_id,reviewer_id\\r\\ncase-1,expert-a\\r\\n"
        csv_path.write_bytes(payload)
        sidecar = {
            "manifestSchema": "coronary-ai.complication-dataset-export",
            "manifestVersion": 1,
            "annotationSchemaVersion": 1,
            "csvFileName": csv_path.name,
            "csvSha256": hashlib.sha256(payload).hexdigest(),
            "csvByteLength": len(payload),
            "caseCount": 1,
            "assessmentCount": 1,
            "eligibleConsensusCaseCount": 1,
            "excludedCaseCount": 0,
            "metadataOnly": True,
            "sourceImageBytesIncluded": False,
            "deidentificationIndependentlyVerified": False,
            "clinicalValidityEstablished": False,
        }
        sidecar_path.write_text(json.dumps(sidecar), encoding="utf-8")
        complication_counts = {
            kind: {"train": int(kind == "perforation"), "val": 0, "test": 0, "excluded": 0}
            for kind in ("dissection", "perforation", "myocardial_bridge")
        }
        eligible_counts = {
            kind: {
                split: {"present": int(kind == "perforation" and split == "train"), "absent": 0}
                for split in ("train", "val", "test")
            }
            for kind in ("dissection", "perforation", "myocardial_bridge")
        }
        sidecar["caseCountsByComplicationAndSplit"] = complication_counts
        sidecar["eligibleLabelCountsByComplicationAndSplit"] = {
            kind: {
                **eligible_counts[kind],
                "excluded": {"present": 0, "absent": 0},
            }
            for kind in eligible_counts
        }
        sidecar_path.write_text(json.dumps(sidecar), encoding="utf-8")
        structural_report = {
            "caseCount": 1,
            "assessmentCount": 1,
            "consensusEligibleCaseCount": 1,
            "splitCaseCounts": {"excluded": 0},
            "complicationCaseCountsBySplit": complication_counts,
            "consensusEligibleLabelCountsByComplicationAndSplit": eligible_counts,
        }
        sidecar_path.write_text(json.dumps(sidecar), encoding="utf-8")
        result = validate_export_manifest(csv_path, sidecar_path, structural_report)
        self.assertTrue(result["passed"], result["issues"])
        self.assertEqual(sidecar["csvSha256"], result["csvSha256"])

    def test_rejects_export_sidecar_aggregate_count_mismatch(self):
        csv_path = self.root / "complication-annotations.csv"
        sidecar_path = self.root / "export-manifest.json"
        payload = b"case_id\\r\\ncase-1\\r\\n"
        csv_path.write_bytes(payload)
        sidecar = {
            "manifestSchema": "coronary-ai.complication-dataset-export",
            "manifestVersion": 1,
            "annotationSchemaVersion": 1,
            "csvFileName": csv_path.name,
            "csvSha256": hashlib.sha256(payload).hexdigest(),
            "csvByteLength": len(payload),
            "caseCount": 99,
            "assessmentCount": 1,
            "eligibleConsensusCaseCount": 1,
            "excludedCaseCount": 0,
            "metadataOnly": True,
            "sourceImageBytesIncluded": False,
            "deidentificationIndependentlyVerified": False,
            "clinicalValidityEstablished": False,
        }
        sidecar_path.write_text(json.dumps(sidecar), encoding="utf-8")
        complication_counts = {
            kind: {"train": int(kind == "perforation"), "val": 0, "test": 0, "excluded": 0}
            for kind in ("dissection", "perforation", "myocardial_bridge")
        }
        eligible_counts = {
            kind: {
                split: {"present": int(kind == "perforation" and split == "train"), "absent": 0}
                for split in ("train", "val", "test")
            }
            for kind in ("dissection", "perforation", "myocardial_bridge")
        }
        sidecar["caseCountsByComplicationAndSplit"] = complication_counts
        sidecar["eligibleLabelCountsByComplicationAndSplit"] = {
            kind: {
                **eligible_counts[kind],
                "excluded": {"present": 0, "absent": 0},
            }
            for kind in eligible_counts
        }
        structural_report = {
            "caseCount": 1,
            "assessmentCount": 1,
            "consensusEligibleCaseCount": 1,
            "splitCaseCounts": {"excluded": 0},
            "complicationCaseCountsBySplit": complication_counts,
            "consensusEligibleLabelCountsByComplicationAndSplit": eligible_counts,
        }
        result = validate_export_manifest(csv_path, sidecar_path, structural_report)
        self.assertFalse(result["passed"])
        self.assertTrue(any("caseCount does not match" in issue for issue in result["issues"]))

    def test_rejects_unexpected_export_sidecar_fields(self):
        csv_path = self.root / "complication-annotations.csv"
        sidecar_path = self.root / "export-manifest.json"
        payload = b"case_id\\r\\ncase-1\\r\\n"
        csv_path.write_bytes(payload)
        sidecar = {
            "manifestSchema": "coronary-ai.complication-dataset-export",
            "manifestVersion": 1,
            "annotationSchemaVersion": 1,
            "csvFileName": csv_path.name,
            "csvSha256": hashlib.sha256(payload).hexdigest(),
            "csvByteLength": len(payload),
            "caseCount": 1,
            "assessmentCount": 1,
            "eligibleConsensusCaseCount": 1,
            "excludedCaseCount": 0,
            "metadataOnly": True,
            "sourceImageBytesIncluded": False,
            "deidentificationIndependentlyVerified": False,
            "clinicalValidityEstablished": False,
            "patient_id": "must-not-be-exported",
        }
        sidecar_path.write_text(json.dumps(sidecar), encoding="utf-8")
        result = validate_export_manifest(csv_path, sidecar_path)
        self.assertFalse(result["passed"])
        self.assertTrue(any("unsupported fields" in issue for issue in result["issues"]))

    def test_rejects_modified_csv_against_android_export_sidecar(self):
        csv_path = self.root / "complication-annotations.csv"
        sidecar_path = self.root / "export-manifest.json"
        payload = b"case_id\\r\\ncase-1\\r\\n"
        csv_path.write_bytes(payload)
        sidecar = {
            "manifestSchema": "coronary-ai.complication-dataset-export",
            "manifestVersion": 1,
            "annotationSchemaVersion": 1,
            "csvFileName": csv_path.name,
            "csvSha256": hashlib.sha256(payload).hexdigest(),
            "csvByteLength": len(payload),
            "caseCount": 1,
            "assessmentCount": 1,
            "eligibleConsensusCaseCount": 1,
            "excludedCaseCount": 0,
            "metadataOnly": True,
            "sourceImageBytesIncluded": False,
            "deidentificationIndependentlyVerified": False,
            "clinicalValidityEstablished": False,
        }
        sidecar_path.write_text(json.dumps(sidecar), encoding="utf-8")
        csv_path.write_bytes(payload + b"tampered")
        result = validate_export_manifest(csv_path, sidecar_path)
        self.assertFalse(result["passed"])
        self.assertTrue(any("SHA-256 does not match" in issue for issue in result["issues"]))
        self.assertTrue(any("byte length does not match" in issue for issue in result["issues"]))

    def test_requires_nonempty_train_validation_and_test_splits(self):
        self.rows = [row for row in self.rows if row["split"] != "test"]
        self._write()
        result = validate(self.manifest)
        self.assertFalse(result["passed"])
        self.assertTrue(any("required split 'test'" in issue for issue in result["issues"]))


if __name__ == "__main__":
    unittest.main()
