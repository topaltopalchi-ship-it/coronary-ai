#!/usr/bin/env python3
"""Research-only, test-split evaluator for expert-consensus complication predictions.

Predictions are one probability per eligible case and complication. Thresholds
and abstention bounds are supplied before evaluation; this tool never tunes them.
It does not train a model or establish clinical validity.
"""
import argparse
import csv
import json
import math
import random
from collections import defaultdict
from pathlib import Path

COMPLICATIONS = {"dissection", "perforation", "myocardial_bridge"}
INDEX_SCHEMA = "coronary-ai.complication-frame-index"


def _read_index(path):
    cases = {}
    with Path(path).open("r", encoding="utf-8") as handle:
        for line_no, line in enumerate(handle, 1):
            if not line.strip():
                continue
            try:
                item = json.loads(line)
            except json.JSONDecodeError as exc:
                raise ValueError(f"index line {line_no} is invalid JSON") from exc
            required = {"schema", "version", "case_id", "patient_group_id", "split",
                        "complication_type", "label", "researchOnly", "clinicalValidityEstablished"}
            if not isinstance(item, dict) or not required.issubset(item):
                raise ValueError(f"index line {line_no} is missing required fields")
            if (item["schema"] != INDEX_SCHEMA or type(item["version"]) is not int
                    or item["version"] != 1):
                raise ValueError(f"index line {line_no} has unsupported schema/version")
            if item["researchOnly"] is not True or item["clinicalValidityEstablished"] is not False:
                raise ValueError(f"index line {line_no} has unsafe research/clinical flags")
            case_id = item["case_id"]
            patient = item["patient_group_id"]
            complication = item["complication_type"]
            split = item["split"]
            label = item["label"]
            if not all(isinstance(v, str) and v.strip() for v in (case_id, patient)):
                raise ValueError(f"index line {line_no} has empty case or patient key")
            if not isinstance(split, str) or split not in {"train", "val", "test", "excluded"}:
                raise ValueError(f"index line {line_no} has invalid split; expected train, val, test, or excluded")
            if (not isinstance(complication, str) or complication not in COMPLICATIONS
                    or not isinstance(label, str) or label not in {"present", "absent"}):
                raise ValueError(f"index line {line_no} has invalid target label/type")
            if case_id in cases:
                raise ValueError(f"duplicate case_id in frame index: {case_id}")
            cases[case_id] = item
    if not cases:
        raise ValueError("frame index is empty")
    split_by_patient = defaultdict(set)
    for item in cases.values():
        split_by_patient[item["patient_group_id"]].add(item["split"])
    if any(len(splits) != 1 for splits in split_by_patient.values()):
        raise ValueError("patient-level split leakage detected in frame index")
    return cases


def _read_predictions(path, cases):
    predictions = {}
    model_versions = set()
    with Path(path).open("r", newline="", encoding="utf-8-sig") as handle:
        reader = csv.DictReader(handle)
        required = {"case_id", "complication_type", "model_version", "probability"}
        if not reader.fieldnames or not required.issubset(reader.fieldnames):
            raise ValueError("prediction CSV requires case_id, complication_type, model_version, probability")
        for line_no, row in enumerate(reader, 2):
            case_id = (row.get("case_id") or "").strip()
            complication = (row.get("complication_type") or "").strip().lower()
            model_version = (row.get("model_version") or "").strip()
            if not case_id or not model_version:
                raise ValueError(f"prediction line {line_no} has empty case_id/model_version")
            if case_id not in cases:
                raise ValueError(f"prediction line {line_no} references an unknown case")
            case = cases[case_id]
            if case["split"] != "test":
                raise ValueError("evaluation accepts test-split cases only")
            if complication != case["complication_type"]:
                raise ValueError(f"prediction complication type mismatch for case {case_id}")
            try:
                probability = float(row["probability"])
            except (TypeError, ValueError) as exc:
                raise ValueError(f"prediction line {line_no} has invalid probability") from exc
            if not math.isfinite(probability) or not 0.0 <= probability <= 1.0:
                raise ValueError(f"prediction line {line_no} probability must be finite and in [0,1]")
            key = (case_id, complication)
            if key in predictions:
                raise ValueError(f"duplicate prediction for case {case_id}")
            predictions[key] = probability
            model_versions.add(model_version)
    if len(model_versions) != 1:
        raise ValueError("all predictions must use exactly one non-empty model_version")
    expected = {(case_id, item["complication_type"]) for case_id, item in cases.items()
                if item["split"] == "test"}
    if set(predictions) != expected:
        missing = len(expected - set(predictions))
        extra = len(set(predictions) - expected)
        raise ValueError(f"prediction coverage mismatch (missing={missing}, extra={extra})")
    return predictions, next(iter(model_versions))


def _auc_roc(labels, scores):
    positives = sum(labels)
    negatives = len(labels) - positives
    if not positives or not negatives:
        return None
    ordered = sorted(zip(scores, labels), key=lambda pair: pair[0])
    rank_sum = 0.0
    i = 0
    while i < len(ordered):
        j = i + 1
        while j < len(ordered) and ordered[j][0] == ordered[i][0]:
            j += 1
        average_rank = ((i + 1) + j) / 2.0
        rank_sum += average_rank * sum(label for _, label in ordered[i:j])
        i = j
    return (rank_sum - positives * (positives + 1) / 2.0) / (positives * negatives)


def _auc_pr(labels, scores):
    positives = sum(labels)
    if not positives:
        return None
    points = [(0.0, 1.0)]
    for threshold in sorted(set(scores), reverse=True):
        predicted = [score >= threshold for score in scores]
        tp = sum(p and y for p, y in zip(predicted, labels))
        fp = sum(p and not y for p, y in zip(predicted, labels))
        points.append((tp / positives, tp / (tp + fp) if tp + fp else 1.0))
    points.sort(key=lambda point: point[0])
    area = 0.0
    for (r0, p0), (r1, p1) in zip(points, points[1:]):
        area += (r1 - r0) * (p0 + p1) / 2.0
    return area


def _metrics(labels, scores, threshold, abstain_low, abstain_high):
    decisions = [1 if score >= threshold else 0 for score in scores]
    tp = sum(p == 1 and y == 1 for p, y in zip(decisions, labels))
    tn = sum(p == 0 and y == 0 for p, y in zip(decisions, labels))
    fp = sum(p == 1 and y == 0 for p, y in zip(decisions, labels))
    fn = sum(p == 0 and y == 1 for p, y in zip(decisions, labels))
    sensitivity = tp / (tp + fn) if tp + fn else None
    specificity = tn / (tn + fp) if tn + fp else None
    precision = tp / (tp + fp) if tp + fp else None
    npv = tn / (tn + fn) if tn + fn else None
    accuracy = (tp + tn) / len(labels) if labels else None
    balanced = ((sensitivity + specificity) / 2.0
                if sensitivity is not None and specificity is not None else None)
    f1 = (2 * tp / (2 * tp + fp + fn)) if 2 * tp + fp + fn else None
    brier = sum((score - label) ** 2 for score, label in zip(scores, labels)) / len(labels)
    accepted = [i for i, score in enumerate(scores)
                if score < abstain_low or score > abstain_high]
    accepted_labels = [labels[i] for i in accepted]
    accepted_scores = [scores[i] for i in accepted]
    accepted_decisions = [1 if score >= threshold else 0 for score in accepted_scores]
    selective_correct = sum(p == y for p, y in zip(accepted_decisions, accepted_labels))
    return {
        "caseCount": len(labels), "positiveCount": sum(labels), "negativeCount": len(labels) - sum(labels),
        "threshold": threshold, "confusionMatrix": {"tp": tp, "fp": fp, "tn": tn, "fn": fn},
        "sensitivity": sensitivity, "specificity": specificity, "ppv": precision, "npv": npv,
        "accuracy": accuracy, "balancedAccuracy": balanced, "f1": f1,
        "auroc": _auc_roc(labels, scores), "auprc": _auc_pr(labels, scores), "brierScore": brier,
        "abstentionBand": {"lowInclusive": abstain_low, "highInclusive": abstain_high},
        "coverage": len(accepted) / len(labels) if labels else None,
        "selectiveAccuracy": selective_correct / len(accepted) if accepted else None,
        "abstainedCount": len(labels) - len(accepted),
        "calibrationBins": _calibration_bins(labels, scores),
    }


def _calibration_bins(labels, scores, bins=10):
    result = []
    for index in range(bins):
        lower, upper = index / bins, (index + 1) / bins
        members = [(y, p) for y, p in zip(labels, scores)
                   if lower <= p < upper or (index == bins - 1 and p == 1.0)]
        result.append({
            "lower": lower, "upper": upper, "count": len(members),
            "meanPredictedProbability": sum(p for _, p in members) / len(members) if members else None,
            "observedPositiveRate": sum(y for y, _ in members) / len(members) if members else None,
        })
    return result


def _percentile(values, fraction):
    ordered = sorted(values)
    if not ordered:
        return None
    position = (len(ordered) - 1) * fraction
    lower = int(math.floor(position))
    upper = int(math.ceil(position))
    if lower == upper:
        return ordered[lower]
    weight = position - lower
    return ordered[lower] * (1.0 - weight) + ordered[upper] * weight


def _patient_bootstrap_intervals(patient_labels, patient_scores, threshold,
                                 abstain_low, abstain_high, seed=20261215,
                                 replicates=1000):
    """Percentile intervals from patient-cluster resampling, never frame-level resampling."""
    patient_keys = sorted(patient_labels)
    if len(patient_keys) < 2:
        return {"method": "patient_cluster_percentile", "seed": seed,
                "replicates": replicates, "patientCount": len(patient_keys),
                "status": "INSUFFICIENT_PATIENTS", "intervals": {}}
    rng = random.Random(seed)
    metric_names = ("sensitivity", "specificity", "accuracy", "auroc", "auprc", "brierScore")
    samples = {name: [] for name in metric_names}
    for _ in range(replicates):
        chosen = [rng.choice(patient_keys) for _ in patient_keys]
        labels, scores = [], []
        for patient in chosen:
            labels.extend(patient_labels[patient])
            scores.extend(patient_scores[patient])
        result = _metrics(labels, scores, threshold, abstain_low, abstain_high)
        for name in metric_names:
            value = result[name]
            if value is not None and math.isfinite(value):
                samples[name].append(value)
    intervals = {}
    for name, values in samples.items():
        intervals[name] = {
            "lower95": _percentile(values, 0.025),
            "upper95": _percentile(values, 0.975),
            "validReplicates": len(values),
        }
    return {"method": "patient_cluster_percentile", "seed": seed,
            "replicates": replicates, "patientCount": len(patient_keys),
            "status": "RESEARCH_ONLY", "intervals": intervals}


def evaluate(index_path, predictions_path, output_path, thresholds, abstain_low, abstain_high):
    if not (0.0 <= abstain_low <= abstain_high <= 1.0):
        raise ValueError("abstention bounds must satisfy 0 <= low <= high <= 1")
    if set(thresholds) != COMPLICATIONS or any(
        not math.isfinite(value) or not 0.0 <= value <= 1.0 for value in thresholds.values()
    ):
        raise ValueError("a fixed [0,1] threshold is required for each complication type")
    cases = _read_index(index_path)
    predictions, model_version = _read_predictions(predictions_path, cases)
    reports = {}
    for complication in sorted(COMPLICATIONS):
        patient_labels = defaultdict(list)
        patient_scores = defaultdict(list)
        for (case_id, kind), probability in predictions.items():
            if kind != complication:
                continue
            patient = cases[case_id]["patient_group_id"]
            patient_labels[patient].append(1 if cases[case_id]["label"] == "present" else 0)
            patient_scores[patient].append(probability)
        labels = [label for values in patient_labels.values() for label in values]
        scores = [score for values in patient_scores.values() for score in values]
        if not labels:
            reports[complication] = {"caseCount": 0, "status": "NO_TEST_CASES"}
            continue
        reports[complication] = _metrics(labels, scores, thresholds[complication],
                                         abstain_low, abstain_high)
        reports[complication]["patientClusterBootstrap95CI"] = _patient_bootstrap_intervals(
            patient_labels, patient_scores, thresholds[complication],
            abstain_low, abstain_high)
        reports[complication]["status"] = "RESEARCH_ONLY"
    output = {
        "schema": "coronary-ai.complication-model-evaluation",
        "version": 1,
        "modelVersion": model_version,
        "evaluationSplit": "test",
        "thresholdsPreSpecified": True,
        "thresholds": thresholds,
        "resultsByComplication": reports,
        "researchOnly": True,
        "clinicalValidityEstablished": False,
        "treatmentRecommendationAllowed": False,
        "note": "Metrics are descriptive research results; no clinical performance or safety claim is established.",
    }
    Path(output_path).write_text(json.dumps(output, indent=2, sort_keys=True) + "\n", encoding="utf-8")
    return output


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--frame-index", required=True)
    parser.add_argument("--predictions", required=True)
    parser.add_argument("--output", required=True)
    parser.add_argument("--dissection-threshold", type=float, required=True)
    parser.add_argument("--perforation-threshold", type=float, required=True)
    parser.add_argument("--myocardial-bridge-threshold", type=float, required=True)
    parser.add_argument("--abstain-low", type=float, default=0.35)
    parser.add_argument("--abstain-high", type=float, default=0.65)
    args = parser.parse_args()
    evaluate(args.frame_index, args.predictions, args.output, {
        "dissection": args.dissection_threshold,
        "perforation": args.perforation_threshold,
        "myocardial_bridge": args.myocardial_bridge_threshold,
    }, args.abstain_low, args.abstain_high)


if __name__ == "__main__":
    main()
