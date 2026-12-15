import hashlib
import json
import tempfile
import unittest
from pathlib import Path

import numpy as np
from PIL import Image

from training.train_complication_region_segmenter import (
    binary_metrics,
    choose_threshold,
    load_and_validate_index,
    patient_cluster_bootstrap,
)


def digest(path):
    return hashlib.sha256(Path(path).read_bytes()).hexdigest()


class ComplicationRegionTrainerInputTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.base = Path(self.tmp.name)
        self.dataset = self.base / "dataset"
        self.masks = self.base / "masks"
        self.dataset.mkdir()
        self.masks.mkdir()
        self.index = self.base / "index.jsonl"
        self.rows = []
        for split in ("train", "val", "test"):
            for label, patient_suffix in (("present", "positive"), ("absent", "negative")):
                patient = f"{split}-{patient_suffix}"
                case = f"case-{split}-{patient_suffix}"
                source_path = self.dataset / f"{case}.dcm"
                source_path.write_bytes(f"synthetic-source-{case}".encode())
                source_hash = digest(source_path)
                image_path = self.dataset / f"{case}.png"
                Image.new("RGB", (16, 16), (90, 90, 90)).save(image_path)
                for reviewer in ("reviewer-1", "reviewer-2"):
                    mask_path = self.masks / f"{case}-{reviewer}.png"
                    mask = Image.new("L", (16, 16), 0)
                    if label == "present":
                        for x in range(3, 10):
                            for y in range(4, 12):
                                mask.putpixel((x, y), 255)
                    mask.save(mask_path)
                    self.rows.append({
                        "schema": "coronary-ai.complication-segmentation-sample",
                        "version": 1,
                        "case_id": case,
                        "patient_group_id": patient,
                        "split": split,
                        "complication_type": "dissection",
                        "region": "intimal_flap",
                        "source_mode": "still_image",
                        "source_id": f"source-{case}",
                        "source_sha256": source_hash,
                        "source_path": source_path.name,
                        "frame_index": 0,
                        "source_frame_path": image_path.name,
                        "source_frame_sha256": digest(image_path),
                        "reviewer_id": reviewer,
                        "reviewer_discipline": "interventional_cardiology",
                        "label": label,
                        "mask_path": mask_path.name,
                        "mask_sha256": digest(mask_path),
                        "width": 16,
                        "height": 16,
                        "researchOnly": True,
                        "clinicalValidityEstablished": False,
                    })
        self.write_rows(self.rows)

    def tearDown(self):
        self.tmp.cleanup()

    def write_rows(self, rows):
        self.index.write_text(
            "".join(json.dumps(row) + "\n" for row in rows), encoding="utf-8"
        )

    def load(self):
        return load_and_validate_index(
            self.index, self.dataset, self.masks, "dissection", "intimal_flap"
        )

    def test_accepts_patient_disjoint_binary_mask_index(self):
        records = self.load()
        self.assertEqual(12, len(records))
        self.assertEqual(2, len({r["patient_group_id"] for r in records if r["split"] == "train"}))
        self.assertTrue(all("_image_path" in r and "_mask_path" in r for r in records))

    def test_rejects_patient_level_split_leakage(self):
        rows = [dict(row) for row in self.rows]
        rows[-1]["patient_group_id"] = "train-positive"
        self.write_rows(rows)
        with self.assertRaisesRegex(ValueError, "patient-level split leakage"):
            self.load()

    def test_rejects_changed_original_source_hash(self):
        rows = [dict(row) for row in self.rows]
        source_path = self.dataset / rows[0]["source_path"]
        source_path.write_bytes(b"changed-source-bytes")
        self.write_rows(rows)
        with self.assertRaisesRegex(ValueError, "source checksum mismatch"):
            self.load()

    def test_rejects_tampered_mask_hash(self):
        rows = [dict(row) for row in self.rows]
        rows[0]["mask_sha256"] = "0" * 64
        self.write_rows(rows)
        with self.assertRaisesRegex(ValueError, "mask checksum mismatch"):
            self.load()

    def test_rejects_non_binary_mask_even_with_updated_hash(self):
        rows = [dict(row) for row in self.rows]
        target = self.masks / rows[0]["mask_path"]
        with Image.open(target) as source:
            mask = source.copy()
        mask.putpixel((0, 0), 127)
        mask.save(target)
        rows[0]["mask_sha256"] = digest(target)
        self.write_rows(rows)
        with self.assertRaisesRegex(ValueError, "not binary"):
            self.load()

    def test_rejects_wrong_task_region(self):
        with self.assertRaisesRegex(ValueError, "not valid"):
            load_and_validate_index(
                self.index, self.dataset, self.masks, "perforation", "intimal_flap"
            )

    def test_selects_threshold_on_validation_probabilities(self):
        labels = np.array([0, 0, 1, 1], dtype=np.uint8)
        probabilities = np.array([0.1, 0.2, 0.8, 0.9], dtype=np.float32)
        threshold, dice = choose_threshold(labels, probabilities)
        self.assertGreaterEqual(threshold, 0.2)
        self.assertLessEqual(threshold, 0.8)
        self.assertAlmostEqual(1.0, dice, places=6)

    def test_patient_cluster_bootstrap_is_deterministic(self):
        labels = {
            "p1": np.array([0, 1], dtype=np.uint8),
            "p2": np.array([0, 1], dtype=np.uint8),
        }
        probs = {
            "p1": np.array([0.1, 0.9], dtype=np.float32),
            "p2": np.array([0.2, 0.8], dtype=np.float32),
        }
        first = patient_cluster_bootstrap(labels, probs, 0.5, seed=7, replicates=100)
        second = patient_cluster_bootstrap(labels, probs, 0.5, seed=7, replicates=100)
        self.assertEqual(first, second)
        self.assertEqual("RESEARCH_ONLY", first["status"])

    def test_pixel_metrics_report_expected_perfect_result(self):
        labels = np.array([0, 0, 1, 1], dtype=np.uint8)
        probabilities = np.array([0.1, 0.2, 0.8, 0.9], dtype=np.float32)
        metrics = binary_metrics(labels, probabilities, 0.5)
        self.assertEqual(1.0, metrics["pixelDice"])
        self.assertEqual({"tp": 2, "fp": 0, "tn": 2, "fn": 0},
                         metrics["pixelConfusionMatrix"])


if __name__ == "__main__":
    unittest.main()
