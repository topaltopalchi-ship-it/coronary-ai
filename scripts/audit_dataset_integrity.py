import csv
import hashlib
import json
from collections import defaultdict
from pathlib import Path

from PIL import Image

SPLITS = ("train", "val", "test")
IMAGE_EXTENSIONS = {".png", ".jpg", ".jpeg", ".tif", ".tiff"}


def sha256(path):
    digest = hashlib.sha256()
    with path.open("rb") as handle:
        for chunk in iter(lambda: handle.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def dhash(path):
    with Image.open(path) as image:
        image = image.convert("L").resize((9, 8))
        pixels = list(image.getdata())
    bits = 0
    for row in range(8):
        for col in range(8):
            bits = (bits << 1) | (pixels[row * 9 + col] > pixels[row * 9 + col + 1])
    return bits


def hamming(a, b):
    return (a ^ b).bit_count()


def norm_path(value):
    return str(value or "").strip().replace("\\", "/").lstrip("./").lower()


def main():
    import argparse
    parser = argparse.ArgumentParser()
    parser.add_argument("--data", default="data/stenosis_binary_dataset")
    parser.add_argument("--output", default="outputs/dataset_audit")
    args = parser.parse_args()
    root, output = Path(args.data), Path(args.output)
    output.mkdir(parents=True, exist_ok=True)

    report = {
        "scope": "metadata and image-integrity audit only; not patient identity verification",
        "split_counts": {},
        "mask_pairing": {},
        "exact_duplicate_groups": [],
        "near_duplicate_cross_split_pairs_hamming_le_3": [],
        "manifest": {},
        "warnings": [],
    }
    records = []
    for split in SPLITS:
        image_dir, mask_dir = root / split / "images", root / split / "masks"
        images = sorted(p for p in image_dir.rglob("*") if p.is_file() and p.suffix.lower() in IMAGE_EXTENSIONS)
        masks = sorted(p for p in mask_dir.rglob("*") if p.is_file() and p.name.lower().endswith("_mask.png"))

        image_keys = defaultdict(list)
        mask_keys = defaultdict(list)
        for p in images:
            image_keys[p.stem.lower()].append(p)
        for p in masks:
            mask_keys[p.name[:-9].lower()].append(p)
        missing_masks = sorted(k for k in image_keys if k not in mask_keys)
        orphan_masks = sorted(k for k in mask_keys if k not in image_keys)
        ambiguous_pairs = sorted(k for k in image_keys.keys() & mask_keys.keys()
                                 if len(image_keys[k]) != 1 or len(mask_keys[k]) != 1)
        report["split_counts"][split] = {"images": len(images), "masks": len(masks)}
        report["mask_pairing"][split] = {
            "images_without_matching_mask": sum(len(image_keys[k]) for k in missing_masks),
            "masks_without_matching_image": sum(len(mask_keys[k]) for k in orphan_masks),
            "ambiguous_pair_keys": len(ambiguous_pairs),
            "examples_missing_masks": missing_masks[:20],
            "examples_orphan_masks": orphan_masks[:20],
            "examples_ambiguous_pair_keys": ambiguous_pairs[:20],
        }
        for path in images:
            records.append({
                "split": split, "path": path, "name": path.name,
                "relative_path": path.relative_to(root).as_posix(),
                "sha256": sha256(path), "dhash": dhash(path),
            })

    by_hash = defaultdict(list)
    for record in records:
        by_hash[record["sha256"]].append(record)
    for digest, group in by_hash.items():
        if len(group) > 1:
            report["exact_duplicate_groups"].append({
                "sha256_prefix": digest[:12],
                "count": len(group),
                "splits": sorted({item["split"] for item in group}),
                "files": [item["relative_path"] for item in group[:20]],
            })

    unique_records = []
    seen = set()
    for item in records:
        key = (item["split"], item["sha256"])
        if key not in seen:
            unique_records.append(item)
            seen.add(key)
    for i, left in enumerate(unique_records):
        for right in unique_records[i + 1:]:
            if left["split"] == right["split"] or left["sha256"] == right["sha256"]:
                continue
            distance = hamming(left["dhash"], right["dhash"])
            if distance <= 3:
                report["near_duplicate_cross_split_pairs_hamming_le_3"].append({
                    "left": left["relative_path"],
                    "right": right["relative_path"],
                    "dhash_distance": distance,
                })

    manifest = root / "stenosis_manifest.csv"
    summary = {"exists": manifest.exists(), "patient_level_split_check": "not_assessed"}
    if manifest.exists():
        with manifest.open("r", encoding="utf-8-sig", newline="") as handle:
            reader = csv.DictReader(handle)
            headers = reader.fieldnames or []
            rows = list(reader)
        normalize = lambda value: "".join(ch for ch in (value or "").lower() if ch.isalnum())
        patient_cols = [h for h in headers if normalize(h) in {"patientid", "subjectid"}]
        image_cols = [h for h in headers if normalize(h) in {"image", "imagefile", "imagename", "imagepath", "filename", "filepath", "path"}]
        summary.update({
            "row_count": len(rows), "column_names": headers,
            "patient_id_columns": patient_cols, "image_file_columns": image_cols,
        })
        if len(patient_cols) != 1 or len(image_cols) != 1:
            summary["patient_level_split_check"] = "failed_missing_unambiguous_patient_or_image_column"
        else:
            patient_col, image_col = patient_cols[0], image_cols[0]
            indexes = defaultdict(set)
            for idx, item in enumerate(records):
                path = item["path"]
                keys = {
                    norm_path(item["relative_path"]),
                    norm_path(path.relative_to(root / item["split"] / "images").as_posix()),
                    norm_path(path.name),
                }
                for key in keys:
                    if key:
                        indexes[key].add(idx)
            patient_splits = defaultdict(set)
            matched_indices = set()
            unmatched_rows = empty_patient_rows = ambiguous_rows = duplicate_image_rows = 0
            row_to_index = []
            for row in rows:
                raw = norm_path(row.get(image_col))
                patient = (row.get(patient_col) or "").strip()
                candidates = indexes.get(raw, set()) if raw else set()
                if not candidates and raw:
                    candidates = indexes.get(norm_path(Path(raw).name), set())
                if not candidates:
                    unmatched_rows += 1
                    row_to_index.append(None)
                    continue
                if len(candidates) != 1:
                    ambiguous_rows += 1
                    row_to_index.append(None)
                    continue
                idx = next(iter(candidates))
                if idx in matched_indices:
                    duplicate_image_rows += 1
                    row_to_index.append(None)
                    continue
                matched_indices.add(idx)
                row_to_index.append(idx)
                if not patient:
                    empty_patient_rows += 1
                    continue
                patient_splits[patient].add(records[idx]["split"])

            patients_crossing = sum(1 for splitset in patient_splits.values() if len(splitset) > 1)
            all_images_mapped = len(matched_indices) == len(records)
            passed = (
                bool(records) and len(rows) == len(records) and all_images_mapped
                and unmatched_rows == 0 and empty_patient_rows == 0
                and ambiguous_rows == 0 and duplicate_image_rows == 0
                and patients_crossing == 0
            )
            summary.update({
                "manifest_rows_matched": len(matched_indices),
                "manifest_rows_unmatched": unmatched_rows,
                "rows_with_empty_patient_id": empty_patient_rows,
                "ambiguous_image_rows": ambiguous_rows,
                "duplicate_manifest_image_rows": duplicate_image_rows,
                "all_dataset_images_mapped": all_images_mapped,
                "unique_patient_count_matched": len(patient_splits),
                "patients_appearing_in_multiple_splits": patients_crossing,
                "patient_level_split_check": "passed" if passed else "failed_incomplete_or_patient_leakage",
            })
    else:
        summary["patient_level_split_check"] = "failed_manifest_missing"
    report["manifest"] = summary

    if any(v["images_without_matching_mask"] or v["masks_without_matching_image"] or v["ambiguous_pair_keys"] for v in report["mask_pairing"].values()):
        report["warnings"].append("Some image-mask pairs are missing, ambiguous, or unmatched.")
    if report["exact_duplicate_groups"]:
        report["warnings"].append("Exact duplicate images exist; inspect cross-split groups before training.")
    if report["near_duplicate_cross_split_pairs_hamming_le_3"]:
        report["warnings"].append("Perceptual near-duplicate candidates exist; visually review them.")
    if not manifest.exists():
        report["warnings"].append("stenosis_manifest.csv was not found in the downloaded dataset.")
    report_path = output / "dataset_audit.json"
    report_path.write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")
    print(json.dumps(report, ensure_ascii=False, indent=2))
    print(f"AUDIT_REPORT: {report_path}")


if __name__ == "__main__":
    main()
