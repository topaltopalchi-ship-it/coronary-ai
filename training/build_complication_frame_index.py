#!/usr/bin/env python3
"""Build a local, hash-verified frame index from independently reviewed cases.

This creates metadata only. It never trains a model, copies source images, or
turns bounding boxes into pixel masks.
"""
import argparse
import csv
import hashlib
import json
import re
from collections import Counter
from pathlib import Path, PurePosixPath

from PIL import Image

from training.validate_complication_dataset import (
    REQUIRED,
    validate,
    validate_export_manifest,
)

SHA256 = re.compile(r"^[a-f0-9]{64}$")
ASSET_SCHEMA = "coronary-ai.complication-frame-assets"
INDEX_SCHEMA = "coronary-ai.complication-frame-index"


def _sha256(path):
    digest = hashlib.sha256()
    with Path(path).open("rb") as handle:
        for chunk in iter(lambda: handle.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def _safe_file(root, relative_path, description):
    if not isinstance(relative_path, str) or not relative_path.strip():
        raise ValueError(f"{description} path must be a non-empty relative path")
    if "\\\\" in relative_path:
        raise ValueError(f"{description} path must use POSIX separators")
    posix = PurePosixPath(relative_path)
    if posix.is_absolute() or any(part in {"", ".", ".."} for part in posix.parts):
        raise ValueError(f"{description} path must not be absolute or traverse directories")
    root_resolved = Path(root).resolve()
    candidate = (root_resolved / Path(*posix.parts)).resolve()
    if not candidate.is_relative_to(root_resolved):
        raise ValueError(f"{description} path resolves outside the dataset root")
    if not candidate.is_file():
        raise ValueError(f"{description} file does not exist")
    return candidate


def _load_cases(csv_path):
    with Path(csv_path).open("r", newline="", encoding="utf-8-sig") as handle:
        reader = csv.DictReader(handle)
        if reader.fieldnames is None or not REQUIRED.issubset(set(reader.fieldnames)):
            raise ValueError("annotation CSV is missing required columns")
        cases = {}
        for row in reader:
            case_id = (row.get("case_id") or "").strip()
            if not case_id:
                raise ValueError("annotation CSV contains an empty case_id")
            cases.setdefault(case_id, []).append(row)
    if not cases:
        raise ValueError("annotation CSV contains no cases")
    return cases


def _case_consensus(rows):
    invariant_fields = (
        "patient_group_id", "split", "source_id", "source_sha256",
        "source_mode", "view_id", "vessel_segment_id", "complication_type",
        "frame_indices", "adjudication_json",
    )
    first = rows[0]
    for field in invariant_fields:
        if any(row.get(field) != first.get(field) for row in rows):
            raise ValueError(f"case contains inconsistent {field}")
    reviewers = [row["reviewer_id"] for row in rows]
    if len(rows) < 2 or len(set(reviewers)) != len(rows):
        return None
    labels = {row["label"] for row in rows}
    adjudication_text = (first.get("adjudication_json") or "").strip()
    if adjudication_text:
        # A third-reviewer adjudication is meaningful only for a genuine
        # disagreement; the structural validator checks identity and chronology.
        if len(labels) < 2:
            return None
        adjudication = json.loads(adjudication_text)
        label = adjudication["final_label"]
    else:
        if len(labels) != 1 or next(iter(labels)) not in {"present", "absent"}:
            return None
        label = next(iter(labels))
        adjudication = None
    if label not in {"present", "absent"}:
        return None
    frames = [int(value.strip()) for value in first["frame_indices"].split(";") if value.strip()]
    if not frames or len(frames) != len(set(frames)) or any(value < 0 for value in frames):
        raise ValueError("case frame_indices are invalid")
    reviews = []
    for row in sorted(rows, key=lambda item: item["reviewer_id"]):
        reviews.append({
            "reviewer_id": row["reviewer_id"],
            "reviewer_discipline": row["reviewer_discipline"],
            "label": row["label"],
            "reviewed_at_epoch_ms": int(row["reviewed_at_epoch_ms"]),
            "evidence_boxes": json.loads(row["evidence_boxes_json"] or "[]"),
            "temporal_evidence": json.loads(row["temporal_evidence_json"] or "{}"),
            "rationale_code": row["rationale_code"],
        })
    return {
        "case_id": first["case_id"],
        "patient_group_id": first["patient_group_id"],
        "split": first["split"],
        "source_id": first["source_id"],
        "source_sha256": first["source_sha256"],
        "source_mode": first["source_mode"],
        "view_id": first["view_id"],
        "vessel_segment_id": first["vessel_segment_id"],
        "complication_type": first["complication_type"],
        "label": label,
        "frame_indices": frames,
        "reviews": reviews,
        "adjudication": adjudication,
    }


def _load_asset_inventory(inventory_path):
    payload = json.loads(Path(inventory_path).read_text(encoding="utf-8"))
    if not isinstance(payload, dict) or set(payload) != {"schema", "version", "assets"}:
        raise ValueError("asset inventory must contain exactly schema, version, and assets")
    if payload["schema"] != ASSET_SCHEMA or payload["version"] != 1:
        raise ValueError("unsupported complication frame asset inventory schema/version")
    if not isinstance(payload["assets"], list):
        raise ValueError("asset inventory assets must be an array")
    assets = {}
    for asset in payload["assets"]:
        if not isinstance(asset, dict) or set(asset) != {
            "case_id", "source_id", "source_sha256", "source_path", "frames"
        }:
            raise ValueError("each asset must contain exactly the documented fields")
        case_id = asset["case_id"]
        if not isinstance(case_id, str) or not case_id.strip() or case_id in assets:
            raise ValueError("asset inventory case_id values must be unique non-empty strings")
        if not isinstance(asset["source_sha256"], str) or not SHA256.fullmatch(asset["source_sha256"]):
            raise ValueError("asset source_sha256 must be lowercase SHA-256")
        if not isinstance(asset["frames"], list):
            raise ValueError("asset frames must be an array")
        frame_map = {}
        for frame in asset["frames"]:
            if not isinstance(frame, dict) or set(frame) != {"frame_index", "path", "sha256"}:
                raise ValueError("each frame asset must contain exactly frame_index, path, and sha256")
            index = frame["frame_index"]
            if not isinstance(index, int) or isinstance(index, bool) or index < 0 or index in frame_map:
                raise ValueError("frame indices must be unique non-negative integers")
            if not isinstance(frame["sha256"], str) or not SHA256.fullmatch(frame["sha256"]):
                raise ValueError("frame sha256 must be lowercase SHA-256")
            frame_map[index] = frame
        assets[case_id] = {**asset, "_frame_map": frame_map}
    return assets


def build_frame_index(csv_path, export_manifest_path, inventory_path, dataset_root,
                      output_jsonl, output_manifest):
    csv_path = Path(csv_path)
    export_manifest_path = Path(export_manifest_path)
    inventory_path = Path(inventory_path)
    output_jsonl = Path(output_jsonl)
    output_manifest = Path(output_manifest)
    inputs = {csv_path.resolve(), export_manifest_path.resolve(), inventory_path.resolve()}
    if output_jsonl.resolve() in inputs or output_manifest.resolve() in inputs:
        raise ValueError("output files must not overwrite any input")
    if output_jsonl.resolve() == output_manifest.resolve():
        raise ValueError("JSONL and manifest outputs must be different files")

    structural = validate(csv_path)
    if not structural.get("passed"):
        raise ValueError("annotation validation failed: " + "; ".join(structural.get("issues", [])))
    integrity = validate_export_manifest(csv_path, export_manifest_path, structural)
    if not integrity.get("passed"):
        raise ValueError("export manifest validation failed: " + "; ".join(integrity.get("issues", [])))

    grouped = _load_cases(csv_path)
    eligible = []
    for rows in grouped.values():
        case = _case_consensus(rows)
        if case is not None and case["split"] != "excluded":
            eligible.append(case)

    assets = _load_asset_inventory(inventory_path)
    eligible_ids = {case["case_id"] for case in eligible}
    if set(assets) != eligible_ids:
        missing = len(eligible_ids - set(assets))
        extra = len(set(assets) - eligible_ids)
        raise ValueError(f"asset inventory case coverage mismatch (missing={missing}, extra={extra})")

    root = Path(dataset_root).resolve()
    if not root.is_dir():
        raise ValueError("dataset root must be an existing directory")
    if output_jsonl.resolve().is_relative_to(root) or output_manifest.resolve().is_relative_to(root):
        raise ValueError("index outputs must be outside the source dataset root")
    records = []
    counts = Counter()
    for case in sorted(eligible, key=lambda item: item["case_id"]):
        asset = assets[case["case_id"]]
        if asset["source_id"] != case["source_id"] or asset["source_sha256"] != case["source_sha256"]:
            raise ValueError(f"source provenance mismatch for case {case['case_id']}")
        source_file = _safe_file(root, asset["source_path"], "source")
        if _sha256(source_file) != case["source_sha256"]:
            raise ValueError(f"source SHA-256 mismatch for case {case['case_id']}")
        frame_map = asset["_frame_map"]
        if set(frame_map) != set(case["frame_indices"]):
            raise ValueError(f"frame inventory does not exactly match annotated frames for case {case['case_id']}")
        frame_assets = []
        for frame_index in case["frame_indices"]:
            frame = frame_map[frame_index]
            frame_file = _safe_file(root, frame["path"], "frame")
            if _sha256(frame_file) != frame["sha256"]:
                raise ValueError(f"frame SHA-256 mismatch for case {case['case_id']} frame {frame_index}")
            try:
                with Image.open(frame_file) as image:
                    image_format = image.format
                    width, height = image.size
                    image.verify()
                if image_format not in {"PNG", "JPEG"} or width <= 0 or height <= 0:
                    raise ValueError("frame must be a readable PNG/JPEG with positive dimensions")
            except Exception as exc:
                raise ValueError(f"invalid frame image for case {case['case_id']} frame {frame_index}: {exc}") from exc
            frame_assets.append({
                "frame_index": frame_index,
                "path": frame["path"],
                "sha256": frame["sha256"],
                "width": width,
                "height": height,
            })
        record = {
            "schema": INDEX_SCHEMA,
            "version": 1,
            **{key: case[key] for key in (
                "case_id", "patient_group_id", "split", "source_id", "source_sha256",
                "source_mode", "view_id", "vessel_segment_id", "complication_type",
                "label", "reviews", "adjudication",
            )},
            "frames": frame_assets,
            "sourceImageBytesIncluded": False,
            "researchOnly": True,
            "clinicalValidityEstablished": False,
        }
        records.append(record)
        counts[f"{case['complication_type']}|{case['split']}|{case['label']}"] += 1

    output_jsonl.parent.mkdir(parents=True, exist_ok=True)
    jsonl_bytes = "".join(
        json.dumps(record, sort_keys=True, separators=(",", ":")) + "\n"
        for record in records
    ).encode("utf-8")
    output_jsonl.write_bytes(jsonl_bytes)
    manifest = {
        "schema": INDEX_SCHEMA,
        "version": 1,
        "recordCount": len(records),
        "jsonlFileName": output_jsonl.name,
        "jsonlByteLength": len(jsonl_bytes),
        "jsonlSha256": hashlib.sha256(jsonl_bytes).hexdigest(),
        "countsByComplicationSplitLabel": dict(sorted(counts.items())),
        "metadataOnly": True,
        "sourceImageBytesIncluded": False,
        "clinicalValidityEstablished": False,
        "researchOnly": True,
    }
    output_manifest.parent.mkdir(parents=True, exist_ok=True)
    output_manifest.write_text(json.dumps(manifest, sort_keys=True, indent=2) + "\n", encoding="utf-8")
    return manifest


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--csv", type=Path, required=True)
    parser.add_argument("--export-manifest", type=Path, required=True)
    parser.add_argument("--assets-json", type=Path, required=True)
    parser.add_argument("--dataset-root", type=Path, required=True)
    parser.add_argument("--output-jsonl", type=Path, required=True)
    parser.add_argument("--output-manifest", type=Path, required=True)
    args = parser.parse_args()
    manifest = build_frame_index(
        args.csv, args.export_manifest, args.assets_json, args.dataset_root,
        args.output_jsonl, args.output_manifest,
    )
    print(json.dumps({
        "passed": True,
        "recordCount": manifest["recordCount"],
        "clinicalValidityEstablished": False,
        "researchOnly": True,
    }, indent=2))


if __name__ == "__main__":
    main()
