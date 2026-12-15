import csv
import tempfile
import unittest
from pathlib import Path

from training.validate_complication_annotations import validate


FIELDS = [
    "split", "case_id", "study_id", "source_id", "finding_type", "case_label",
    "view_identifier", "frame_indices", "cardiac_phases", "adequate_visualization",
    "annotator_1", "annotator_2", "adjudication_status", "protocol_version"
]


class ComplicationAnnotationValidatorTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.root = Path(self.temp.name)
        self.manifest = self.root / "annotations.csv"

    def tearDown(self):
        self.temp.cleanup()

    def write_rows(self, rows):
        with self.manifest.open("w", newline="", encoding="utf-8") as handle:
            writer = csv.DictWriter(handle, fieldnames=FIELDS)
            writer.writeheader()
            writer.writerows(rows)

    def row(self, **overrides):
        result = {
            "split": "train", "case_id": "case_A", "study_id": "study_A",
            "source_id": "source_A", "finding_type": "DISSECTION",
            "case_label": "PRESENT", "view_identifier": "LAO_30",
            "frame_indices": "12", "cardiac_phases": "UNKNOWN",
            "adequate_visualization": "true", "annotator_1": "reader_A",
            "annotator_2": "reader_B", "adjudication_status": "ADJUDICATED",
            "protocol_version": "1.0"
        }
        result.update(overrides)
        return result

    def test_accepts_reviewed_dissection_candidate(self):
        self.write_rows([
            self.row(),
            self.row(split="val", case_id="case_B", study_id="study_B", source_id="source_B"),
            self.row(split="test", case_id="case_C", study_id="study_C", source_id="source_C")
        ])
        result = validate(self.manifest)
        self.assertTrue(result["passed"], result["issues"])
        self.assertFalse(result["clinicalTruthValidated"])

    def test_requires_two_frames_for_perforation(self):
        self.write_rows([self.row(finding_type="PERFORATION", frame_indices="4")])
        result = validate(self.manifest)
        self.assertFalse(result["passed"])
        self.assertTrue(any("two distinct Cine" in issue for issue in result["issues"]))

    def test_requires_both_phases_for_bridge(self):
        self.write_rows([self.row(finding_type="MYOCARDIAL_BRIDGE", cardiac_phases="SYSTOLE")])
        result = validate(self.manifest)
        self.assertFalse(result["passed"])
        self.assertTrue(any("SYSTOLE and DIASTOLE" in issue for issue in result["issues"]))

    def test_rejects_absent_without_adequate_visualization(self):
        self.write_rows([self.row(case_label="ABSENT", adequate_visualization="false", frame_indices="")])
        result = validate(self.manifest)
        self.assertFalse(result["passed"])
        self.assertTrue(any("ABSENT requires" in issue for issue in result["issues"]))

    def test_rejects_case_leakage_across_splits(self):
        self.write_rows([
            self.row(split="train"),
            self.row(split="test", study_id="study_A2", source_id="source_A2")
        ])
        result = validate(self.manifest)
        self.assertFalse(result["passed"])
        self.assertTrue(any("leakage across splits" in issue for issue in result["issues"]))


if __name__ == "__main__":
    unittest.main()
