#!/usr/bin/env python3
"""Validate external-teacher pseudo-labels and create a local training manifest."""
from __future__ import annotations

import argparse
import csv
import json
from pathlib import Path

from PIL import Image


REQUIRED = {
    "sample_id", "study_group_id", "image_path", "mask_path",
    "teacher_model", "task", "confidence", "inference_status", "quality_passed",
}


def safe_file(root: Path, relative: str, field: str) -> Path:
    candidate = (root / relative).resolve()
    if root != candidate and root not in candidate.parents:
        raise ValueError(f"{field} escapes data-root")
    if not candidate.is_file():
        raise ValueError(f"{field} does not exist: {relative}")
    return candidate


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--queue", required=True, help="Local JSONL queue file")
    parser.add_argument("--data-root", required=True, help="Private local image/mask directory")
    parser.add_argument("--output", required=True, help="Output CSV manifest outside the public repository")
    parser.add_argument("--min-confidence", type=float, default=0.90)
    args = parser.parse_args()

    if not 0.0 <= args.min_confidence <= 1.0:
        raise SystemExit("--min-confidence must be between 0 and 1")

    root = Path(args.data_root).resolve()
    queue_path = Path(args.queue).resolve()
    output_path = Path(args.output).resolve()
    accepted, rejected, seen = [], [], set()
    queue_task = None

    with queue_path.open(encoding="utf-8") as handle:
        for line_number, line in enumerate(handle, 1):
            if not line.strip():
                continue
            try:
                row = json.loads(line)
                missing = REQUIRED - set(row)
                if missing:
                    raise ValueError(f"missing fields: {sorted(missing)}")
                sample_id = str(row["sample_id"]).strip()
                group_id = str(row["study_group_id"]).strip()
                if not sample_id or not group_id:
                    raise ValueError("sample_id and random study_group_id are required")
                if sample_id in seen:
                    raise ValueError("duplicate sample_id")
                seen.add(sample_id)

                task = str(row["task"]).strip().lower()
                if task not in {"stenosis", "vessel"}:
                    raise ValueError("task must be stenosis or vessel")
                if queue_task is not None and task != queue_task:
                    raise ValueError("mixed tasks in one queue; use separate stenosis and vessel queues")

                confidence = float(row["confidence"])
                if not 0.0 <= confidence <= 1.0:
                    raise ValueError("confidence must be in [0,1]")
                if confidence < args.min_confidence:
                    raise ValueError("below confidence admission threshold")
                if row["inference_status"] != "success":
                    raise ValueError("teacher inference did not succeed")
                if row["quality_passed"] is not True:
                    raise ValueError("quality gate did not pass")
                if not str(row["teacher_model"]).strip():
                    raise ValueError("teacher_model is empty")

                image_path = safe_file(root, str(row["image_path"]), "image_path")
                mask_path = safe_file(root, str(row["mask_path"]), "mask_path")
                with Image.open(image_path) as image:
                    image_size = image.size
                    image.verify()
                with Image.open(mask_path) as mask:
                    mask_size = mask.size
                    mask.verify()
                if image_size != mask_size:
                    raise ValueError(f"image/mask dimensions differ: {image_size} vs {mask_size}")

                image_rel = image_path.relative_to(root).as_posix()
                mask_rel = mask_path.relative_to(root).as_posix()
                queue_task = task
                accepted.append({
                    "task": task,
                    "image_path": image_rel,
                    "mask_path": mask_rel,
                    # Random per-study grouping key, never a direct patient identifier.
                    "patient_id": group_id,
                    "confidence": confidence,
                })
            except Exception as exc:
                rejected.append({"line": line_number, "reason": str(exc)})

    unique_groups = {row["patient_id"] for row in accepted}
    output_path.parent.mkdir(parents=True, exist_ok=True)
    with output_path.open("w", newline="", encoding="utf-8") as handle:
        writer = csv.DictWriter(handle, fieldnames=[
            "task", "image_path", "mask_path", "patient_id", "confidence"
        ])
        writer.writeheader()
        writer.writerows(accepted)

    report = {
        "task": queue_task,
        "accepted_samples": len(accepted),
        "rejected_samples": len(rejected),
        "distinct_study_groups": len(unique_groups),
        "minimum_confidence": args.min_confidence,
        "training_ready": len(unique_groups) >= 5 and len(accepted) > 0,
        "manifest": str(output_path),
        "rejections": rejected,
        "warning": (
            "Teacher confidence is not proof of correctness. Keep an independent "
            "test set and do not auto-promote candidate weights into the clinical app."
        ),
    }
    print(json.dumps(report, indent=2))
    if not report["training_ready"]:
        raise SystemExit("Queue is not training-ready: need samples from at least 5 distinct study groups.")


if __name__ == "__main__":
    main()
