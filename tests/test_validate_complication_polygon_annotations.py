import json
import tempfile
import unittest
from pathlib import Path

from training.validate_complication_polygon_annotations import SCHEMA, validate


def record(reviewer, points=None, **overrides):
    item = {
        "schema": SCHEMA, "version": 1, "case_id": "case-a",
        "patient_group_id": "patient-a", "split": "train",
        "complication_type": "dissection", "source_id": "source-a",
        "source_sha256": "a" * 64, "source_mode": "still_image",
        "frame_index": 3, "reviewer_id": reviewer,
        "reviewer_discipline": "interventional_cardiology", "label": "present",
        "polygons": [{"region": "intimal_flap", "points": points or [[0.1, 0.1], [0.8, 0.1], [0.7, 0.6], [0.2, 0.8]]}],
        "reviewed_at_epoch_ms": 1000 if reviewer == "r1" else 2000,
        "governance_reference": "IRB-APPROVAL-1", "deidentified": True,
    }
    item.update(overrides)
    return item


class PolygonAnnotationValidatorTests(unittest.TestCase):
    def validate_rows(self, rows):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "annotations.jsonl"
            path.write_text("".join(json.dumps(row) + "\n" for row in rows), encoding="utf-8")
            return validate(path)

    def test_two_independent_reviewers_produce_eligible_consensus_frame(self):
        report = self.validate_rows([record("r1"), record("r2")])
        self.assertTrue(report["valid"])
        self.assertEqual(1, report["eligibleConsensusFrameCount"])
        self.assertFalse(report["maskRasterizationPerformed"])

    def test_rejects_self_intersecting_polygon(self):
        bowtie = [[0.1, 0.1], [0.8, 0.8], [0.1, 0.8], [0.8, 0.1]]
        report = self.validate_rows([record("r1", bowtie), record("r2", bowtie)])
        self.assertFalse(report["valid"])
        self.assertTrue(any("self-intersect" in issue for issue in report["issues"]))

    def test_rejects_polygon_region_for_wrong_complication(self):
        rows = [record("r1", complication_type="perforation", source_mode="cine_sequence"),
                record("r2", complication_type="perforation", source_mode="cine_sequence")]
        report = self.validate_rows(rows)
        self.assertFalse(report["valid"])
        self.assertTrue(any("region is not valid" in issue for issue in report["issues"]))

    def test_one_reviewer_is_unresolved_not_training_eligible(self):
        report = self.validate_rows([record("r1")])
        self.assertTrue(report["valid"])
        self.assertEqual(0, report["eligibleConsensusFrameCount"])
        self.assertEqual(1, report["unresolvedFrameCount"])

    def test_disagreement_is_unresolved(self):
        second = record("r2", label="absent", polygons=[])
        report = self.validate_rows([record("r1"), second])
        self.assertTrue(report["valid"])
        self.assertEqual(0, report["eligibleConsensusFrameCount"])
        self.assertEqual(1, report["unresolvedFrameCount"])

    def test_rejects_patient_level_split_leakage(self):
        rows = [record("r1"), record("r2"),
                record("r3", case_id="case-b", split="test"),
                record("r4", case_id="case-b", split="test")]
        report = self.validate_rows(rows)
        self.assertFalse(report["valid"])
        self.assertTrue(any("patient-level split leakage" in issue for issue in report["issues"]))

    def test_rejects_boolean_coordinate(self):
        points = [[0.1, 0.1], [True, 0.1], [0.7, 0.8]]
        report = self.validate_rows([record("r1", points), record("r2", points)])
        self.assertFalse(report["valid"])
        self.assertTrue(any("finite numbers" in issue for issue in report["issues"]))


if __name__ == "__main__":
    unittest.main()
