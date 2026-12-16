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


def main():
    import argparse
    parser = argparse.ArgumentParser()
    parser.add_argument("--data", default="data/stenosis_binary_dataset")
    parser.add_argument("--output", default="outputs/dataset_audit")
    args = parser.parse_args()
    root, output = Path(args.data), Path(args.output)
    output.mkdir(parents=True, exist_ok=True)

    files_by_split = {}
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
        image_keys = {p.stem for p in images}
        mask_keys = {p.name[:-9] for p in masks}
        missing_masks = sorted(image_keys - mask_keys)
        orphan_masks = sorted(mask_keys - image_keys)
        report["split_counts"][split] = {"images": len(images), "masks": len(masks)}
        report["mask_pairing"][split] = {
            "images_without_matching_mask": len(missing_masks),
            "masks_without_matching_image": len(orphan_masks),
            "examples_missing_masks": missing_masks[:20],
            "examples_orphan_masks": orphan_masks[:20],
        }
        files_by_split[split] = images
        for path in images:
            records.append({"split": split, "path": path, "name": path.name, "sha256": sha256(path), "dhash": dhash(path)})

    by_hash = defaultdict(list)
    for record in records:
        by_hash[record["sha256"]].append(record)
    for digest, group in by_hash.items():
        splits = sorted({item["split"] for item in group})
        if len(group) > 1:
            report["exact_duplicate_groups"].append({
                "sha256_prefix": digest[:12],
                "count": len(group),
                "splits": splits,
                "files": [f'{item["split"]}/{item["name"]}' for item in group[:20]],
            })

    # Compare only across splits; a perceptual match is a review candidate, not proof.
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
                    "left": f'{left["split"]}/{left["name"]}',
                    "right": f'{right["split"]}/{right["name"]}',
                    "dhash_distance": distance,
                })

    manifest = root / "stenosis_manifest.csv"
    manifest_summary = {"exists": manifest.exists(), "patient_level_split_check": "not_assessed"}
    if manifest.exists():
        with manifest.open("r", encoding="utf-8-sig", newline="") as handle:
            reader = csv.DictReader(handle)
            headers = reader.fieldnames or []
            rows = list(reader)
        normalize = lambda value: "".join(ch for ch in (value or "").lower() if ch.isalnum())
        patient_cols = [h for h in headers if normalize(h) in {"patientid", "subjectid"}]
        image_cols = [h for h in headers if normalize(h) in {"image", "imagefile", "imagename", "imagepath", "filename", "filepath", "path"}]
        manifest_summary.update({
            "row_count": len(rows),
            "column_names": headers,
            "patient_id_columns": patient_cols,
            "image_file_columns": image_cols,
        })
        if len(patient_cols) != 1 or len(image_cols) != 1:
            manifest_summary["patient_level_split_check"] = "failed_missing_unambiguous_patient_or_image_column"
        else:
            patient_col, image_col = patient_cols[0], image_cols[0]
            split_by_name = defaultdict(set)
            for item in records:
                split_by_name[item["name"].lower()].add(item["split"])
                split_by_name[item["path"].as_posix().lower()].add(item["split"])
                split_by_name[item["path"].name.lower()].add(item["split"])
                split_by_name[item["path"].stem.lower()].add(item["split"])
            patient_splits = defaultdict(set)
            matched_rows, unmatched_rows, empty_patient_rows = 0, 0, 0
            mapped_image_names = set()
            ambiguous_image_rows = 0
            for row in rows:
                raw_name = (row.get(image_col) or "").strip()
                patient_id = (row.get(patient_col) or "").strip()
                if not raw_name:
                    unmatched_rows += 1
                    continue
                candidates = split_by_name.get(Path(raw_name).as_posix().lower(), set())
                if not candidates:
                    candidates = split_by_name.get(Path(raw_name).name.lower(), set())
                if not candidates:
                    candidates = split_by_name.get(Path(raw_name).stem.lower(), set())
                if len(candidates) != 1:
                    unmatched_rows += 1
                    if len(candidates) > 1:
                        ambiguous_image_rows += 1
                    continue
                matched_rows += 1
                mapped_image_names.add((Path(raw_name).name.lower(), next(iter(candidates))))
                if not patient_id:
                    empty_patient_rows += 1
                    continue
                patient_splits[patient_id].update(candidates)
            patients_crossing_splits = sum(1 for splits in patient_splits.values() if len(splits) > 1)
            all_images_mapped = all(
                (item["name"].lower(), item["split"]) in mapped_image_names
                for item in records
            )
            passed = (
                matched_rows > 0
                and all_images_mapped
                and unmatched_rows == 0
                and empty_patient_rows == 0
                and ambiguous_image_rows == 0
                and patients_crossing_splits == 0
            )
            manifest_summary.update({
                "manifest_rows_matched": matched_rows,
                "manifest_rows_unmatched": unmatched_rows,
                "rows_with_empty_patient_id": empty_patient_rows,
                "ambiguous_image_rows": ambiguous_image_rows,
                "all_dataset_images_mapped": all_images_mapped,
                "unique_patient_count_matched": len(patient_splits),
                "patients_appearing_in_multiple_splits": patients_crossing_splits,
                "patient_level_split_check": "passed" if passed else "failed_incomplete_or_patient_leakage",
            })
    else:
        manifest_summary["patient_level_split_check"] = "failed_manifest_missing"
    report["manifest"] = manifest_summary

    if any(v["images_without_matching_mask"] or v["masks_without_matching_image"] for v in report["mask_pairing"].values()):
        report["warnings"].append("Some image-mask pairs are missing or unmatched.")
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
