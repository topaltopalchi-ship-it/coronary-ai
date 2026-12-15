#!/usr/bin/env python3
"""Independently validate expert complication-mask manifests and local assets.

This is a local-only structural/integrity check. It does not infer pathology,
resolve reviewer disagreement, train models, or establish clinical validity.
"""
import argparse
import hashlib
import json
import re
from collections import Counter, defaultdict
from pathlib import Path, PurePosixPath

from PIL import Image

ASSET_SCHEMA = "coronary-ai.complication-frame-assets"
MASK_SCHEMA = "coronary-ai.complication-expert-mask-manifest"
SHA256 = re.compile(r"^[a-f0-9]{64}$")
SPLITS = {"train", "val", "test", "excluded"}
COMPLICATIONS = {"dissection", "perforation", "myocardial_bridge"}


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
        raise ValueError(f"{description} path is missing or resolves outside its root")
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


def validate(manifest_path, inventory_path, dataset_root, mask_root):
    manifest_path, inventory_path = Path(manifest_path), Path(inventory_path)
    root, masks_root = Path(dataset_root).resolve(), Path(mask_root).resolve()
    if not root.is_dir() or not masks_root.is_dir():
        raise ValueError("dataset root and mask root must be existing directories")
    if masks_root == root or masks_root.is_relative_to(root):
        raise ValueError("mask root must be outside source dataset root")

    manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
    expected_keys = {
        "schema", "version", "researchOnly", "annotationRecordsRasterized",
        "independentReviewerMasks", "masks", "expertContoursMerged",
        "sourceImagesCopied", "clinicalValidityEstablished",
    }
    if not isinstance(manifest, dict) or set(manifest) != expected_keys:
        raise ValueError("mask manifest has missing or unknown top-level fields")
    if manifest["schema"] != MASK_SCHEMA or type(manifest["version"]) is not int or manifest["version"] != 1:
        raise ValueError("unsupported mask manifest schema/version")
    if manifest["researchOnly"] is not True or manifest["expertContoursMerged"] is not False:
        raise ValueError("manifest must remain research-only and preserve independent contours")
    if manifest["sourceImagesCopied"] is not False or manifest["clinicalValidityEstablished"] is not False:
        raise ValueError("manifest safety flags are invalid")
    records = manifest["masks"]
    if not isinstance(records, list) or not records:
        raise ValueError("manifest masks must be a non-empty array")
    for field in ("annotationRecordsRasterized", "independentReviewerMasks"):
        if type(manifest[field]) is not int or manifest[field] != len(records):
            raise ValueError(f"{field} must equal the number of mask records")

    inventory = _load_inventory(inventory_path)
    identities, file_names = set(), set()
    patient_splits, case_splits = {}, {}
    counts = Counter()
    verified_frames, verified_masks = {}, 0

    record_keys = {
        "case_id", "patient_group_id", "split", "complication_type", "source_mode",
        "source_id", "source_sha256", "frame_index", "reviewer_id",
        "reviewer_discipline", "region", "label", "mask_file", "mask_sha256",
        "mask_width", "mask_height", "mask_pixel_values", "source_frame_path",
        "source_frame_sha256",
    }
    for record in records:
        if not isinstance(record, dict) or set(record) != record_keys:
            raise ValueError("each mask record must contain exactly documented fields")
        for field in ("case_id", "patient_group_id", "source_id", "reviewer_id",
                      "reviewer_discipline", "region"):
            if not isinstance(record[field], str) or not record[field].strip():
                raise ValueError(f"{field} must be a non-empty string")
        if record["split"] not in SPLITS or record["complication_type"] not in COMPLICATIONS:
            raise ValueError("invalid split or complication type")
        if record["source_mode"] not in {"still_image", "cine_sequence"}:
            raise ValueError("invalid source mode")
        if record["label"] not in {"present", "absent"}:
            raise ValueError("mask label must be present or absent")
        if type(record["frame_index"]) is not int or record["frame_index"] < 0:
            raise ValueError("frame_index must be a non-negative integer")
        for field in ("mask_width", "mask_height"):
            if type(record[field]) is not int or record[field] <= 0:
                raise ValueError(f"{field} must be a positive integer")
        if record["mask_pixel_values"] != [0, 255]:
            raise ValueError("mask_pixel_values must be exactly [0, 255]")
        for field in ("source_sha256", "source_frame_sha256", "mask_sha256"):
            if not isinstance(record[field], str) or not SHA256.fullmatch(record[field]):
                raise ValueError(f"{field} must be lowercase SHA-256")

        identity = (record["case_id"], record["frame_index"], record["reviewer_id"], record["region"])
        if identity in identities:
            raise ValueError("duplicate case/frame/reviewer/region identity")
        identities.add(identity)
        file_name = record["mask_file"]
        if not isinstance(file_name, str) or not file_name or file_name in file_names:
            raise ValueError("mask_file names must be unique non-empty strings")
        file_names.add(file_name)

        case_id = record["case_id"]
        asset = inventory.get(case_id)
        if asset is None:
            raise ValueError("mask case is absent from frame asset inventory")
        if (record["source_id"], record["source_sha256"]) != (asset["source_id"], asset["source_sha256"]):
            raise ValueError("source identity/hash mismatch against asset inventory")
        source_path = _safe_file(root, asset["source_path"], "source")
        if _sha256(source_path) != record["source_sha256"]:
            raise ValueError("source SHA-256 mismatch")
        frame = asset["_frames"].get(record["frame_index"])
        if frame is None:
            raise ValueError("source frame missing from asset inventory")
        if frame["path"] != record["source_frame_path"] or frame["sha256"] != record["source_frame_sha256"]:
            raise ValueError("source-frame path/hash mismatch against asset inventory")
        frame_path = _safe_file(root, frame["path"], "source frame")
        if _sha256(frame_path) != frame["sha256"]:
            raise ValueError("source-frame SHA-256 mismatch")
        frame_key = (case_id, record["frame_index"])
        if frame_key not in verified_frames:
            with Image.open(frame_path) as source_image:
                if source_image.format not in {"PNG", "JPEG"}:
                    raise ValueError("source frame must be PNG or JPEG")
                source_image.load()
                verified_frames[frame_key] = source_image.size
        source_size = verified_frames[frame_key]
        if source_size != (record["mask_width"], record["mask_height"]):
            raise ValueError("mask dimensions do not match source-frame dimensions")

        mask_path = _safe_file(masks_root, file_name, "mask")
        if _sha256(mask_path) != record["mask_sha256"]:
            raise ValueError("mask SHA-256 mismatch")
        try:
            with Image.open(mask_path) as mask:
                if mask.format != "PNG" or mask.mode != "L":
                    raise ValueError("mask must be an 8-bit grayscale PNG")
                mask.load()
                if mask.size != (record["mask_width"], record["mask_height"]):
                    raise ValueError("actual mask dimensions do not match manifest")
                values = set(mask.getdata())
        except Exception as exc:
            if isinstance(exc, ValueError):
                raise
            raise ValueError(f"unreadable mask image: {exc}") from exc
        if not values.issubset({0, 255}):
            raise ValueError("mask contains pixel values other than 0 and 255")
        if record["label"] == "absent" and values != {0}:
            raise ValueError("absent-label mask must contain only zero-valued pixels")
        if record["label"] == "present" and values != {0, 255}:
            raise ValueError("present-label mask must contain both foreground and background pixels")

        prior_split = patient_splits.setdefault(record["patient_group_id"], record["split"])
        if prior_split != record["split"]:
            raise ValueError("patient-level split leakage detected")
        prior_case_split = case_splits.setdefault(case_id, record["split"])
        if prior_case_split != record["split"]:
            raise ValueError("case-level split inconsistency detected")
        counts[(record["complication_type"], record["split"], record["label"])] += 1
        verified_masks += 1

    # Privacy-safe summary: aggregate values only; never echo pseudonymous keys.
    summary = defaultdict(dict)
    for (complication, split, label), count in sorted(counts.items()):
        summary[complication].setdefault(split, {})[label] = count
    return {
        "valid": True,
        "schema": MASK_SCHEMA,
        "version": 1,
        "researchOnly": True,
        "verifiedMaskCount": verified_masks,
        "verifiedSourceFrameCount": len(verified_frames),
        "caseCount": len(case_splits),
        "patientGroupCount": len(patient_splits),
        "countsByComplicationSplitAndLabel": dict(summary),
        "expertContoursMerged": False,
        "clinicalValidityEstablished": False,
        "issues": [],
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--manifest", required=True, type=Path)
    parser.add_argument("--frame-inventory", required=True, type=Path)
    parser.add_argument("--dataset-root", required=True, type=Path)
    parser.add_argument("--mask-root", required=True, type=Path)
    parser.add_argument("--report", type=Path)
    args = parser.parse_args()
    report = validate(args.manifest, args.frame_inventory, args.dataset_root, args.mask_root)
    encoded = json.dumps(report, indent=2) + "\n"
    if args.report:
        args.report.parent.mkdir(parents=True, exist_ok=True)
        args.report.write_text(encoded, encoding="utf-8")
    print(encoded, end="")


if __name__ == "__main__":
    main()
