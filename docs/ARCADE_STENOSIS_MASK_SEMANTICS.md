# ARCADE stenosis mask semantics

## Verified annotation semantics

The official ARCADE COCO release has separate `syntax` and `stenosis` subsets. Their category dictionary contains coronary branch labels 1–25 and `stenosis` as category 26, but the annotations actually used in each subset are different:

| Official split | Syntax annotations in branch categories 1–25 | Stenosis annotations in category 26 |
|---|---:|---:|
| train | 4,976 | 1,625 |
| val | 1,168 | 406 |
| test | 1,672 | 386 |

The stenosis subset contains **only category-26 annotations**. Its category dictionary listing categories 1–25 does not mean that vessel masks are present in the stenosis annotations.

## Converter contract

`training/convert_arcade_coco.py` therefore emits lesion-only masks using the shared 3-class encoding:

- `0`: background
- `1`: vessel segment — not supplied by the stenosis subset
- `2`: stenosis lesion — category 26

The converter rejects annotations from categories 1–25 in the stenosis subset. It must not infer vessel pixels from the category dictionary, and it must not copy syntax polygons into stenosis masks.

## Training restriction

These lesion-only masks are **not** a complete vessel-plus-lesion segmentation target. `training/validate_dataset.py` explicitly rejects metadata declaring that vessel masks are unavailable, and independently requires vessel pixels in each split.

Syntax and stenosis image filenames overlap, but pixel hashes differ for all 1,500 same-name image pairs in the official release. Filename equality alone does not establish image identity, registration, or coordinate compatibility. No cross-subset mask merge is authorized by this evidence.

The public release also does not provide verified patient/sequence identifiers. The converter records image-level grouping only; patient-level leakage cannot be audited from the public metadata.

## Data-integrity caveat

The official train annotations contain repeated COCO annotation IDs in both subsets (1,348 repeated occurrences in syntax and 560 in stenosis). Validation and test annotation IDs are unique. The converter fails closed on duplicate annotation IDs; these findings require dataset-owner clarification and must not be silently renumbered.

This document describes dataset structure only. It does not establish annotation correctness, diagnostic accuracy, or clinical validity.
