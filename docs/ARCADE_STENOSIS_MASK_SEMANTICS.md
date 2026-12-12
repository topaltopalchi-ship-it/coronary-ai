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

**The official dataset description explicitly identifies these as different image sets for two separate tasks**: coronary vessel-tree/SYNTAX annotation and stenosis/plaque annotation. It describes the stenosis task as a different set of images, not as a second annotation layer over the syntax images ([Zenodo record 10390295](https://zenodo.org/records/10390295); [dataset article, Data Records](https://www.nature.com/articles/s41597-023-02871-z)).

The local audit also finds that filenames overlap for all 1,500 entries, but pixel hashes differ for all 1,500 same-name pairs. This overlap is therefore a naming coincidence within separately released task datasets, not evidence of image pairing. Registration cannot turn two separately sampled images into the same source frame. **Do not pair or merge syntax and stenosis masks by filename, index, image similarity, or geometric registration.** A paired training target would require a separately documented, authoritative correspondence from the dataset owners; absent that, use the stenosis subset only for its own lesion-detection task and syntax only for its own vessel-segment task.

The public release also does not provide verified patient/sequence identifiers. The converter records image-level grouping only; patient-level leakage cannot be audited from the public metadata.

## Data-integrity caveat

The official train annotations contain repeated COCO annotation IDs in both subsets (1,348 repeated occurrences in syntax and 560 in stenosis). Validation and test annotation IDs are unique. The converter fails closed on duplicate annotation IDs; these findings require dataset-owner clarification and must not be silently renumbered.

This document describes dataset structure only. It does not establish annotation correctness, diagnostic accuracy, or clinical validity.
