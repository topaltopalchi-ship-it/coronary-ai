import csv
import json
import tempfile
import unittest
from pathlib import Path

from training.evaluate_complication_models import evaluate


class ComplicationEvaluationTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.root = Path(self.temp.name)
        self.index = self.root / "index.jsonl"
        self.predictions = self.root / "predictions.csv"
        self.output = self.root / "report.json"
        self.items = []
        self.rows = []
        for complication in ("dissection", "perforation", "myocardial_bridge"):
            for label, probability, suffix in (("present", 0.9, "pos"), ("absent", 0.1, "neg")):
                case_id = f"{complication}-{suffix}"
                self.items.append({
                    "schema": "coronary-ai.complication-frame-index",
                    "version": 1,
                    "case_id": case_id,
                    "patient_group_id": f"patient-{case_id}",
                    "split": "test",
                    "complication_type": complication,
                    "label": label,
                    "researchOnly": True,
                    "clinicalValidityEstablished": False,
                })
                self.rows.append({
                    "case_id": case_id,
                    "complication_type": complication,
                    "model_version": "model-0.1.0",
                    "probability": str(probability),
                })
        self._write()

    def tearDown(self):
        self.temp.cleanup()

    def _write(self):
        self.index.write_text("".join(json.dumps(item) + "\n" for item in self.items), encoding="utf-8")
        with self.predictions.open("w", newline="", encoding="utf-8") as handle:
            writer = csv.DictWriter(handle, fieldnames=[
                "case_id", "complication_type", "model_version", "probability"
            ])
            writer.writeheader()
            writer.writerows(self.rows)

    def _thresholds(self):
        return {
            "dissection": 0.5,
            "perforation": 0.5,
            "myocardial_bridge": 0.5,
        }

    def test_reports_metrics_per_complication_on_test_only(self):
        report = evaluate(self.index, self.predictions, self.output, self._thresholds(), 0.35, 0.65)
        self.assertTrue(self.output.exists())
        self.assertEqual("test", report["evaluationSplit"])
        self.assertTrue(report["thresholdsPreSpecified"])
        for complication in self._thresholds():
            metrics = report["resultsByComplication"][complication]
            self.assertEqual(2, metrics["caseCount"])
            self.assertEqual({"tp": 1, "fp": 0, "tn": 1, "fn": 0}, metrics["confusionMatrix"])
            self.assertEqual(1.0, metrics["sensitivity"])
            self.assertEqual(1.0, metrics["specificity"])
            self.assertEqual(1.0, metrics["auroc"])
            self.assertEqual(1.0, metrics["auprc"])
            self.assertEqual(1.0, metrics["coverage"])
            self.assertFalse(report["clinicalValidityEstablished"])

    def test_rejects_unknown_split_token(self):
        self.items[0]["split"] = "testing"
        self._write()
        with self.assertRaisesRegex(ValueError, "invalid split"):
            evaluate(self.index, self.predictions, self.output, self._thresholds(), 0.35, 0.65)

    def test_rejects_boolean_schema_version(self):
        self.items[0]["version"] = True
        self._write()
        with self.assertRaisesRegex(ValueError, "unsupported schema/version"):
            evaluate(self.index, self.predictions, self.output, self._thresholds(), 0.35, 0.65)

    def test_reports_deterministic_patient_cluster_bootstrap_intervals(self):
        first = evaluate(self.index, self.predictions, self.output, self._thresholds(), 0.35, 0.65)
        first_ci = first["resultsByComplication"]["dissection"]["patientClusterBootstrap95CI"]
        second = evaluate(self.index, self.predictions, self.output, self._thresholds(), 0.35, 0.65)
        second_ci = second["resultsByComplication"]["dissection"]["patientClusterBootstrap95CI"]
        self.assertEqual("patient_cluster_percentile", first_ci["method"])
        self.assertEqual(20261215, first_ci["seed"])
        self.assertEqual(2, first_ci["patientCount"])
        self.assertEqual(first_ci, second_ci)
        self.assertEqual(1000, first_ci["replicates"])

    def test_rejects_non_test_case(self):
        self.items[0]["split"] = "val"
        self._write()
        with self.assertRaisesRegex(ValueError, "test-split cases only"):
            evaluate(self.index, self.predictions, self.output, self._thresholds(), 0.35, 0.65)

    def test_rejects_duplicate_prediction(self):
        self.rows.append(dict(self.rows[0]))
        self._write()
        with self.assertRaisesRegex(ValueError, "duplicate prediction"):
            evaluate(self.index, self.predictions, self.output, self._thresholds(), 0.35, 0.65)

    def test_rejects_missing_prediction(self):
        self.rows.pop()
        self._write()
        with self.assertRaisesRegex(ValueError, "coverage mismatch"):
            evaluate(self.index, self.predictions, self.output, self._thresholds(), 0.35, 0.65)

    def test_rejects_invalid_probability(self):
        self.rows[0]["probability"] = "1.1"
        self._write()
        with self.assertRaisesRegex(ValueError, "finite and in"):
            evaluate(self.index, self.predictions, self.output, self._thresholds(), 0.35, 0.65)

    def test_rejects_patient_level_split_leakage(self):
        self.items[0]["patient_group_id"] = "shared-patient"
        self.items[1]["patient_group_id"] = "shared-patient"
        self.items[1]["split"] = "train"
        self._write()
        with self.assertRaisesRegex(ValueError, "patient-level split leakage"):
            evaluate(self.index, self.predictions, self.output, self._thresholds(), 0.35, 0.65)

    def test_abstention_band_reports_coverage(self):
        self.rows[0]["probability"] = "0.5"
        self._write()
        report = evaluate(self.index, self.predictions, self.output, self._thresholds(), 0.35, 0.65)
        metrics = report["resultsByComplication"]["dissection"]
        self.assertEqual(0.5, metrics["coverage"])
        self.assertEqual(1, metrics["abstainedCount"])

    def test_rejects_incomplete_threshold_configuration(self):
        with self.assertRaisesRegex(ValueError, "threshold is required"):
            evaluate(self.index, self.predictions, self.output, {"dissection": 0.5},
                     0.35, 0.65)


if __name__ == "__main__":
    unittest.main()
