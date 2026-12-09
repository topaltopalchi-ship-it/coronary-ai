import csv
import hashlib
import json
from collections import Counter, defaultdict
from pathlib import Path

import numpy as np
from PIL import Image, UnidentifiedImageError

SPLITS = ("train", "val", "test")
IMAGE_EXTENSIONS = {".png", ".jpg", ".jpeg", ".tif", ".tiff"}
MASK_SUFFIX = "_mask.png"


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


def inspect_image(path):
    with Image.open(path) as image:
        image.verify()
    with Image.open(path) as image:
        return {"width": image.width, "height": image.height, "mode": image.mode}


def inspect_mask(path):
    with Image.open(path) as image:
        image.load()
        array = np.asarray(image.convert("L"))
    values, counts = np.unique(array, return_counts=True)
    total = int(array.size)
    positive = int(np.count_nonzero(array))
    return {
        "width": int(array.shape[1]),
        "height": int(array.shape[0]),
        "unique_values": [int(v) for v in values[:64]],
        "unique_value_count": int(len(values)),
        "nonzero_pixels": positive,
        "positive_fraction": positive / total if total else 0.0,
        "empty": positive == 0,
        "value_counts": {str(int(v)): int(c) for v, c in zip(values[:64], counts[:64])},
    }


def main():
    import argparse
    parser = argparse.ArgumentParser()
    parser.add_argument("--data", default="data/stenosis_binary_dataset")
    parser.add_argument("--output", default="outputs/dataset_audit")
    args = parser.parse_args()
    root, output = Path(args.data), Path(args.output)
    output.mkdir(parents=True, exist_ok=True)

    report = {
        "audit_version": 2,
        "scope": "file integrity, image-mask pairing, pixel-mask profile, exact/perceptual duplicates and cautious manifest mapping; not clinical annotation validation or proof of patient identity",
        "split_counts": {},
        "mask_pairing": {},
        "image_file_errors": [],
        "mask_file_errors": [],
        "image_mask_dimension_mismatches": [],
        "mask_quality_summary": {},
        "duplicate_image_stems": {},
        "duplicate_mask_stems": {},
        "exact_duplicate_groups": [],
        "near_duplicate_cross_split_pairs_hamming_le_3": [],
        "manifest": {},
        "warnings": [],
    }
    records = []
    all_stems = defaultdict(list)

    for split in SPLITS:
        image_dir, mask_dir = root / split / "images", root / split / "masks"
        images = sorted(p for p in image_dir.rglob("*") if p.is_file() and p.suffix.lower() in IMAGE_EXTENSIONS) if image_dir.exists() else []
        masks = sorted(p for p in mask_dir.rglob("*") if p.is_file() and p.name.lower().endswith(MASK_SUFFIX)) if mask_dir.exists() else []

        image_by_stem = defaultdict(list)
        mask_by_stem = defaultdict(list)
        for path in images:
            image_by_stem[path.stem.lower()].append(path)
        for path in masks:
            mask_stem = path.name[:-len(MASK_SUFFIX)].lower()
            mask_by_stem[mask_stem].append(path)

        duplicate_image_stems = {k: [str(p.relative_to(root)) for p in v] for k, v in image_by_stem.items() if len(v) > 1}
        duplicate_mask_stems = {k: [str(p.relative_to(root)) for p in v] for k, v in mask_by_stem.items() if len(v) > 1}
        missing_masks = sorted(set(image_by_stem) - set(mask_by_stem))
        orphan_masks = sorted(set(mask_by_stem) - set(image_by_stem))
        ambiguous_pairs = sorted(k for k in set(image_by_stem) & set(mask_by_stem) if len(image_by_stem[k]) != 1 or len(mask_by_stem[k]) != 1)

        report["split_counts"][split] = {"images": len(images), "masks": len(masks)}
        report["mask_pairing"][split] = {
            "images_without_matching_mask": len(missing_masks),
            "masks_without_matching_image": len(orphan_masks),
            "ambiguous_duplicate_stems": len(ambiguous_pairs),
            "examples_missing_masks": missing_masks[:20],
            "examples_orphan_masks": orphan_masks[:20],
            "examples_ambiguous_stems": ambiguous_pairs[:20],
        }
        report["duplicate_image_stems"][split] = duplicate_image_stems
        report["duplicate_mask_stems"][split] = duplicate_mask_stems

        # Compare dimensions for unambiguous image-mask pairs before training resizes them.
        for stem in sorted(set(image_by_stem) & set(mask_by_stem)):
            if len(image_by_stem[stem]) != 1 or len(mask_by_stem[stem]) != 1:
                continue
            image_path, mask_path = image_by_stem[stem][0], mask_by_stem[stem][0]
            try:
                with Image.open(image_path) as image:
                    image_size = image.size
                with Image.open(mask_path) as mask:
                    mask_size = mask.size
                if image_size != mask_size:
                    report["image_mask_dimension_mismatches"].append({
                        "image": str(image_path.relative_to(root)),
                        "mask": str(mask_path.relative_to(root)),
                        "image_size": list(image_size),
                        "mask_size": list(mask_size),
                    })
            except (OSError, ValueError, UnidentifiedImageError):
                # The corresponding file error is recorded in the decoding pass below.
                pass

        mask_profiles = []
        for image_path in images:
            try:
                meta = inspect_image(image_path)
                digest = sha256(image_path)
                perceptual = dhash(image_path)
                records.append({
                    "split": split,
                    "path": image_path,
                    "name": image_path.name,
                    "relative": str(image_path.relative_to(root)),
                    "sha256": digest,
                    "dhash": perceptual,
                    "dimensions": [meta["width"], meta["height"]],
                })
            except (OSError, ValueError, UnidentifiedImageError) as exc:
                report["image_file_errors"].append({"file": str(image_path.relative_to(root)), "error": type(exc).__name__})

        for mask_path in masks:
            try:
                profile = inspect_mask(mask_path)
                profile["file"] = str(mask_path.relative_to(root))
                mask_profiles.append(profile)
                if profile["empty"]:
                    report["warnings"].append(f"Empty mask: {profile['file']}")
                if profile["unique_value_count"] > 2:
                    report["warnings"].append(f"Mask has more than two grayscale values; confirm intended encoding: {profile['file']}")
            except (OSError, ValueError, UnidentifiedImageError) as exc:
                report["mask_file_errors"].append({"file": str(mask_path.relative_to(root)), "error": type(exc).__name__})

        positive_fractions = [x["positive_fraction"] for x in mask_profiles]
        report["mask_quality_summary"][split] = {
            "readable_masks": len(mask_profiles),
            "empty_masks": sum(1 for x in mask_profiles if x["empty"]),
            "masks_with_more_than_two_values": sum(1 for x in mask_profiles if x["unique_value_count"] > 2),
            "positive_fraction_min": min(positive_fractions) if positive_fractions else None,
            "positive_fraction_median": float(np.median(positive_fractions)) if positive_fractions else None,
            "positive_fraction_max": max(positive_fractions) if positive_fractions else None,
            "examples": mask_profiles[:10],
        }

    by_hash = defaultdict(list)
    for record in records:
        by_hash[record["sha256"]].append(record)
    for digest, group in by_hash.items():
        if len(group) > 1:
            report["exact_duplicate_groups"].append({
                "sha256_prefix": digest[:12],
                "count": len(group),
                "splits": sorted({item["split"] for item in group}),
                "files": [item["relative"] for item in group[:30]],
            })

    unique_records, seen = [], set()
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
                    "left": left["relative"],
                    "right": right["relative"],
                    "dhash_distance": distance,
                })

    manifest = root / "stenosis_manifest.csv"
    manifest_summary = {"exists": manifest.exists()}
    if manifest.exists():
        with manifest.open("r", encoding="utf-8-sig", newline="") as handle:
            reader = csv.DictReader(handle)
            headers = reader.fieldnames or []
            rows = list(reader)
        # Do not treat case/accession identifiers as patient identifiers: one
        # patient may have multiple studies or accessions.
        patient_cols = [h for h in headers if any(token in h.lower() for token in ("patient_id", "patientid", "patient_identifier", "subject_id", "subjectid"))]
        image_cols = [h for h in headers if any(token in h.lower() for token in ("image_path", "image_file", "filename", "file_name", "image_name"))]
        manifest_summary.update({
            "row_count": len(rows),
            "column_names": headers,
            "candidate_patient_id_columns": patient_cols,
            "candidate_image_file_columns": image_cols,
            "patient_level_split_check": "not performed unless exactly one patient-ID column and one image-file column are identified",
        })
        if len(patient_cols) == 1 and len(image_cols) == 1:
            patient_col, image_col = patient_cols[0], image_cols[0]
            records_by_name = defaultdict(list)
            for item in records:
                records_by_name[item["name"].lower()].append(item)
                records_by_name[item["path"].stem.lower()].append(item)
            groups = defaultdict(set)
            matched_rows, unmatched_rows, ambiguous_rows = 0, 0, 0
            for row in rows:
                raw_name = (row.get(image_col) or "").strip()
                group_value = (row.get(patient_col) or "").strip()
                if not raw_name or not group_value:
                    unmatched_rows += 1
                    continue
                matches = records_by_name.get(Path(raw_name).name.lower()) or records_by_name.get(Path(raw_name).stem.lower())
                if not matches:
                    unmatched_rows += 1
                    continue
                # A basename that occurs more than once is ambiguous even if
                # every occurrence happens to be in the same split.
                unique_matches = {item["relative"]: item for item in matches}
                if len(unique_matches) != 1:
                    ambiguous_rows += 1
                    continue
                matched_rows += 1
                matched_record = next(iter(unique_matches.values()))
                groups[hashlib.sha256(group_value.encode("utf-8")).hexdigest()].add(matched_record["split"])
            leaking = [sorted(s) for s in groups.values() if len(s) > 1]
            manifest_summary.update({
                "mapping_columns_used": {"image_column": image_col, "patient_id_column": patient_col},
                "manifest_rows_matched_to_dataset": matched_rows,
                "manifest_rows_unmatched": unmatched_rows,
                "manifest_rows_ambiguous": ambiguous_rows,
                "unique_patient_ids_matched": len(groups),
                "patient_ids_appearing_in_multiple_splits": len(leaking),
                "patient_split_check_status": (
                    "review_required"
                    if unmatched_rows or ambiguous_rows or leaking
                    else "completed_no_leakage_detected"
                ),
            })
            if leaking:
                report["warnings"].append(
                    f"{len(leaking)} patient ID(s) appear in more than one dataset split."
                )
            if unmatched_rows or ambiguous_rows:
                report["warnings"].append(
                    "Some manifest rows could not be mapped uniquely to dataset images."
                )
        elif not patient_cols or not image_cols:
            manifest_summary["patient_level_split_check"] = "not possible: explicit patient ID and image filename columns were not identified"
        else:
            manifest_summary["patient_level_split_check"] = "ambiguous: multiple candidate columns; no automatic choice made"

    report["manifest"] = manifest_summary
    if report["image_file_errors"] or report["mask_file_errors"]:
        report["warnings"].append("Unreadable or invalid image/mask files were found.")
    if report["image_mask_dimension_mismatches"]:
        report["warnings"].append("Some paired images and masks have different original dimensions.")
    if any(v["images_without_matching_mask"] or v["masks_without_matching_image"] or v["ambiguous_duplicate_stems"] for v in report["mask_pairing"].values()):
        report["warnings"].append("Image-mask pairing has missing, orphaned, or ambiguous duplicate stems.")
    if any(report["duplicate_mask_stems"].values()):
        report["warnings"].append("Duplicate mask filename stems exist; review pairings before training.")
    if report["exact_duplicate_groups"]:
        report["warnings"].append("Exact duplicate images exist; inspect cross-split groups before training.")
    if report["near_duplicate_cross_split_pairs_hamming_le_3"]:
        report["warnings"].append("Perceptual near-duplicate candidates exist; visually review them.")
    if not manifest.exists():
        report["warnings"].append("stenosis_manifest.csv was not found in the downloaded dataset.")
    if manifest.exists() and manifest_summary.get("patient_level_split_check", "").startswith(("not possible", "ambiguous")):
        report["warnings"].append("Patient-level split leakage could not be reliably assessed from the manifest.")

    report_path = output / "dataset_audit.json"
    report_path.write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")
    print(json.dumps(report, ensure_ascii=False, indent=2))
    print(f"AUDIT_REPORT: {report_path}")


if __name__ == "__main__":
    main()
