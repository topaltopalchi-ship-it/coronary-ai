#!/usr/bin/env python3
"""Rasterize independently reviewed expert polygons into local binary PNG masks.

Each expert's contour is rasterized separately. No averaging, voting, contour
merging, source-image copying, inference, or model training is performed.
"""
import argparse
import hashlib
import json
import re
from collections import defaultdict
from pathlib import Path, PurePosixPath

from PIL import Image, ImageDraw

from training.validate_complication_polygon_annotations import validate

ASSET_SCHEMA = "coronary-ai.complication-frame-assets"
MASK_SCHEMA = "coronary-ai.complication-expert-mask-manifest"
SHA256 = re.compile(r"^[a-f0-9]{64}$")


def _sha256(path):
    digest = hashlib.sha256()
    with Path(path).open("rb") as handle:
        for chunk in iter(lambda: handle.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def _safe_file(root, relative_path, description):
    if not isinstance(relative_path, str) or not relative_path.strip():
        raise ValueError(f"{description} path must be a non-empty relative path")
    if "\\" in relative_path:
        raise ValueError(f"{description} path must use POSIX separators")
    posix = PurePosixPath(relative_path)
    if posix.is_absolute() or any(part in {"", ".", ".."} for part in posix.parts):
        raise ValueError(f"{description} path must not be absolute or traverse directories")
    root_resolved = Path(root).resolve()
    candidate = (root_resolved / Path(*posix.parts)).resolve()
    if not candidate.is_relative_to(root_resolved) or not candidate.is_file():
        raise ValueError(f"{description} path is missing or resolves outside dataset root")
    return candidate


def _load_inventory(path):
    payload = json.loads(Path(path).read_text(encoding="utf-8"))
    if not isinstance(payload, dict) or set(payload) != {"schema", "version", "assets"}:
        raise ValueError("inventory must contain exactly schema, version, and assets")
    if payload["schema"] != ASSET_SCHEMA or type(payload["version"]) is not int or payload["version"] != 1:
        raise ValueError("unsupported frame asset inventory schema/version")
    if not isinstance(payload["assets"], list):
        raise ValueError("inventory assets must be an array")
    result = {}
    for asset in payload["assets"]:
        if not isinstance(asset, dict) or set(asset) != {
            "case_id", "source_id", "source_sha256", "source_path", "frames"
        }:
            raise ValueError("asset entries must contain exact documented fields")
        case_id = asset["case_id"]
        if not isinstance(case_id, str) or not case_id.strip() or case_id in result:
            raise ValueError("asset case_id values must be unique non-empty strings")
        if not isinstance(asset["source_sha256"], str) or not SHA256.fullmatch(asset["source_sha256"]):
            raise ValueError("source_sha256 must be lowercase SHA-256")
        if not isinstance(asset["frames"], list):
            raise ValueError("frames must be an array")
        frames = {}
        for frame in asset["frames"]:
            if not isinstance(frame, dict) or set(frame) != {"frame_index", "path", "sha256"}:
                raise ValueError("frame entries must contain exactly frame_index, path, sha256")
            index = frame["frame_index"]
            if type(index) is not int or index < 0 or index in frames:
                raise ValueError("frame indices must be unique non-negative integers")
            if not isinstance(frame["sha256"], str) or not SHA256.fullmatch(frame["sha256"]):
                raise ValueError("frame sha256 must be lowercase SHA-256")
            frames[index] = frame
        result[case_id] = {**asset, "_frames": frames}
    return result


def _load_annotations(path):
    report = validate(Path(path))
    if not report["valid"]:
        raise ValueError("polygon annotation validation failed: " + "; ".join(report["issues"]))
    grouped = defaultdict(list)
    with Path(path).open("r", encoding="utf-8") as handle:
        for line in handle:
            if not line.strip():
                continue
            row = json.loads(line)
            grouped[(row["case_id"], row["frame_index"])].append(row)
    return grouped


def rasterize(annotations_path, inventory_path, dataset_root, output_dir, manifest_path):
    annotations_path, inventory_path = Path(annotations_path), Path(inventory_path)
    output_dir, manifest_path = Path(output_dir), Path(manifest_path)
    root = Path(dataset_root).resolve()
    if not root.is_dir():
        raise ValueError("dataset root must be an existing directory")
    if output_dir.resolve().is_relative_to(root) or manifest_path.resolve().is_relative_to(root):
        raise ValueError("mask outputs and manifest must be outside source dataset root")
    if output_dir.resolve() == manifest_path.resolve():
        raise ValueError("output directory and manifest path must be different")
    for path in (annotations_path.resolve(), inventory_path.resolve()):
        if output_dir.resolve() == path or manifest_path.resolve() == path:
            raise ValueError("outputs must not overwrite inputs")

    grouped = _load_annotations(annotations_path)
    inventory = _load_inventory(inventory_path)
    case_ids = {case_id for case_id, _ in grouped}
    if set(inventory) != case_ids:
        raise ValueError("inventory case coverage must exactly match annotated cases")

    plans = []
    for (case_id, frame_index), rows in sorted(grouped.items()):
        first = rows[0]
        if len(rows) < 2 or len({row["reviewer_id"] for row in rows}) != len(rows):
            continue
        labels = {row["label"] for row in rows}
        if len(labels) != 1 or "indeterminate" in labels:
            continue
        label = next(iter(labels))
        asset = inventory[case_id]
        if asset["source_id"] != first["source_id"] or asset["source_sha256"] != first["source_sha256"]:
            raise ValueError(f"source provenance mismatch for case {case_id}")
        source_file = _safe_file(root, asset["source_path"], "source")
        if _sha256(source_file) != first["source_sha256"]:
            raise ValueError(f"source SHA-256 mismatch for case {case_id}")
        frame = asset["_frames"].get(frame_index)
        if frame is None:
            raise ValueError(f"missing source frame {frame_index} for case {case_id}")
        frame_file = _safe_file(root, frame["path"], "frame")
        if _sha256(frame_file) != frame["sha256"]:
            raise ValueError(f"frame SHA-256 mismatch for case {case_id}, frame {frame_index}")
        try:
            with Image.open(frame_file) as image:
                if image.format not in {"PNG", "JPEG"}:
                    raise ValueError("source frame must be PNG or JPEG")
                image.load()
                width, height = image.size
        except Exception as exc:
            raise ValueError(f"unreadable source frame for case {case_id}, frame {frame_index}: {exc}") from exc
        for row in rows:
            polygons_by_region = defaultdict(list)
            for polygon in row["polygons"]:
                polygons_by_region[polygon["region"]].append(polygon["points"])
            if label == "absent":
                polygons_by_region["__negative__"] = []
            for region, polygons in sorted(polygons_by_region.items()):
                identity = "\\0".join((case_id, str(frame_index), row["reviewer_id"], region))
                file_key = hashlib.sha256(identity.encode("utf-8")).hexdigest()
                plans.append({
                    "file_key": file_key, "case_id": case_id, "frame_index": frame_index,
                    "patient_group_id": first["patient_group_id"],
                    "split": first["split"], "complication_type": first["complication_type"],
                    "source_mode": first["source_mode"], "source_id": first["source_id"],
                    "source_sha256": first["source_sha256"],
                    "reviewer_id": row["reviewer_id"],
                    "reviewer_discipline": row["reviewer_discipline"],
                    "region": region, "label": label,
                    "polygons": polygons, "width": width, "height": height,
                    "frame_path": frame["path"], "frame_sha256": frame["sha256"],
                })

    if not plans:
        raise ValueError("no case/frame has at least two independent reviewers in label agreement")
    output_dir.mkdir(parents=True, exist_ok=True)
    records = []
    for plan in plans:
        mask = Image.new("L", (plan["width"], plan["height"]), 0)
        draw = ImageDraw.Draw(mask)
        for points in plan["polygons"]:
            pixels = [
                (round(x * (plan["width"] - 1)), round(y * (plan["height"] - 1)))
                for x, y in points
            ]
            draw.polygon(pixels, fill=255)
        filename = plan["file_key"] + ".png"
        target = output_dir / filename
        mask.save(target, format="PNG", optimize=False)
        records.append({
            "case_id": plan["case_id"], "patient_group_id": plan["patient_group_id"],
            "split": plan["split"], "complication_type": plan["complication_type"],
            "source_mode": plan["source_mode"], "source_id": plan["source_id"],
            "source_sha256": plan["source_sha256"],
            "frame_index": plan["frame_index"], "reviewer_id": plan["reviewer_id"],
            "reviewer_discipline": plan["reviewer_discipline"],
            "region": plan["region"], "label": plan["label"], "mask_file": filename,
            "mask_sha256": _sha256(target), "mask_width": plan["width"],
            "mask_height": plan["height"], "mask_pixel_values": [0, 255],
            "source_frame_path": plan["frame_path"],
            "source_frame_sha256": plan["frame_sha256"],
        })
    manifest = {
        "schema": MASK_SCHEMA, "version": 1, "researchOnly": True,
        "annotationRecordsRasterized": len(records),
        "independentReviewerMasks": len(records),
        "masks": records,
        "expertContoursMerged": False,
        "sourceImagesCopied": False,
        "clinicalValidityEstablished": False,
    }
    manifest_path.parent.mkdir(parents=True, exist_ok=True)
    manifest_path.write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")
    return manifest


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--annotations", required=True, type=Path)
    parser.add_argument("--frame-inventory", required=True, type=Path)
    parser.add_argument("--dataset-root", required=True, type=Path)
    parser.add_argument("--output-dir", required=True, type=Path)
    parser.add_argument("--manifest", required=True, type=Path)
    args = parser.parse_args()
    manifest = rasterize(args.annotations, args.frame_inventory, args.dataset_root,
                         args.output_dir, args.manifest)
    print(json.dumps({key: value for key, value in manifest.items() if key != "masks"}, indent=2))


if __name__ == "__main__":
    main()
