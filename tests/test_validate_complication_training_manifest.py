import csv
import tempfile
import unittest
from PIL import Image
from pathlib import Path

from training.validate_complication_training_manifest import validate_manifest


FIELDS = [
    "split", "patient_id", "case_id", "source_id", "frame_index", "image_path",
    "view_identifier", "cardiac_phase", "adequate_visualization", "annotator_1",
    "annotator_2", "adjudication_status", "protocol_version",
    "dissection_label", "perforation_label", "myocardial_bridge_label"
]


class ComplicationTrainingManifestTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.root = Path(self.temp.name)
        self.manifest = self.root / "manifest.csv"
        Image.new("RGB", (16, 16), (32, 64, 96)).save(self.root / "frame.png")

    def tearDown(self):
        self.temp.cleanup()

    def row(self, split, patient, source, frame, **overrides):
        row = {
            "split": split, "patient_id": patient, "case_id": "case_" + patient,
            "source_id": source, "frame_index": str(frame), "image_path": source + "_" + str(frame) + ".png",
            "view_identifier": "LAO_30", "cardiac_phase": "UNKNOWN",
            "adequate_visualization": "true", "annotator_1": "reader_A",
            "annotator_2": "reader_B", "adjudication_status": "ADJUDICATED",
            "protocol_version": "1.0", "dissection_label": "PRESENT",
            "perforation_label": "ABSENT", "myocardial_bridge_label": "INDETERMINATE"
        }
        row.update(overrides)
        image_path = self.root / row["image_path"]
        if not image_path.exists():
            Image.new("RGB", (16, 16), (32, 64, 96)).save(image_path)
        return row

    def write(self, rows):
        with self.manifest.open("w", newline="", encoding="utf-8") as f:
            writer = csv.DictWriter(f, fieldnames=FIELDS)
            writer.writeheader()
            writer.writerows(rows)

    def test_accepts_patient_separated_adjudicated_multilabel_rows(self):
        self.write([
            self.row("train", "p1", "s1", 1, myocardial_bridge_label="PRESENT", image_path="bad.png"),
            self.row("train", "p4", "s4", 2, dissection_label="ABSENT",
                     perforation_label="PRESENT", myocardial_bridge_label="ABSENT"),
            self.row("val", "p2", "s2", 1, myocardial_bridge_label="PRESENT"),
            self.row("val", "p5", "s5", 2, dissection_label="ABSENT",
                     perforation_label="PRESENT", myocardial_bridge_label="ABSENT"),
            self.row("test", "p3", "s3", 1, myocardial_bridge_label="PRESENT"),
            self.row("test", "p6", "s6", 2, dissection_label="ABSENT",
                     perforation_label="PRESENT", myocardial_bridge_label="ABSENT"),
        ])
        result = validate_manifest(self.manifest)
        self.assertTrue(result["passed"], result["issues"])

    def test_rejects_corrupt_image_file(self):
        (self.root / "bad.png").write_bytes(b"not-a-real-image")
        self.write([
            self.row("train", "p1", "s1", 1, myocardial_bridge_label="PRESENT"),
            self.row("train", "p4", "s4", 2, dissection_label="ABSENT",
                     perforation_label="PRESENT", myocardial_bridge_label="ABSENT"),
            self.row("val", "p2", "s2", 1, myocardial_bridge_label="PRESENT"),
            self.row("val", "p5", "s5", 2, dissection_label="ABSENT",
                     perforation_label="PRESENT", myocardial_bridge_label="ABSENT"),
            self.row("test", "p3", "s3", 1, myocardial_bridge_label="PRESENT"),
            self.row("test", "p6", "s6", 2, dissection_label="ABSENT",
                     perforation_label="PRESENT", myocardial_bridge_label="ABSENT"),
        ])
        result = validate_manifest(self.manifest)
        self.assertFalse(result["passed"])
        self.assertTrue(any("unreadable or corrupt" in x for x in result["issues"]))

    def test_rejects_patient_leakage(self):
        self.write([
            self.row("train", "p1", "s1", 1),
            self.row("val", "p1", "s2", 2),
            self.row("test", "p3", "s3", 1),
        ])
        result = validate_manifest(self.manifest)
        self.assertFalse(result["passed"])
        self.assertTrue(any("patient leakage" in x for x in result["issues"]))

    def test_rejects_unadjudicated_annotations(self):
        self.write([
            self.row("train", "p1", "s1", 1, adjudication_status="UNRESOLVED"),
            self.row("val", "p2", "s2", 1),
            self.row("test", "p3", "s3", 1),
        ])
        self.assertFalse(validate_manifest(self.manifest)["passed"])

    def test_rejects_absent_label_without_adequate_view(self):
        self.write([
            self.row("train", "p1", "s1", 1, adequate_visualization="false"),
            self.row("val", "p2", "s2", 1),
            self.row("test", "p3", "s3", 1),
        ])
        result = validate_manifest(self.manifest)
        self.assertFalse(result["passed"])
        self.assertTrue(any("ABSENT requires" in x for x in result["issues"]))


if __name__ == "__main__":
    unittest.main()
