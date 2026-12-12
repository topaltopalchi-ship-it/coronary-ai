# ARCADE stenosis COCO conversion

This converter is for `arcade/stenosis/{train,val,test}` only. It maps the
ARCADE stenosis COCO category IDs to the Android/training three-class mask
contract:

- `0`: background
- `1`: vessel segments (COCO category IDs 1–25)
- `2`: stenosis lesion (COCO category ID 26)

It is **not** for `arcade/syntax`. The ARCADE paper documents the separate
`syntax` and `stenosis` tasks and the COCO polygon annotation structure:
https://doi.org/10.1038/s41597-023-02871-z

## Important split limitation

The public ARCADE release does not provide patient-level or sequence-level
identifiers. The converter therefore uses the official train/val/test split
and writes explicit synthetic grouping tokens of the form
`ARCADE_IMAGE_LEVEL_<split>_<image_id>`. These are **not patient IDs**.
The metadata file records `patientLevelLeakageAudited: false`. Training must
be explicitly opted into image-level evaluation, and results must not be
described as patient-independent. This matches published descriptions of the
public dataset's missing patient/sequence identifiers:
https://pmc.ncbi.nlm.nih.gov/articles/PMC13582580/

## Convert

Use one shared output directory for all three splits. Run once per split,
changing the input paths and split value:

```bash
python training/convert_arcade_coco.py \
  --coco-json /data/arcade/stenosis/train/annotations/train.json \
  --image-dir /data/arcade/stenosis/train/images \
  --output-dir /data/arcade-converted \
  --split train
```

Repeat for `val` and `test`. The converter copies source images into
`images/<split>/`, creates masks under `masks/<split>/`, and appends all
rows to one `coronary_manifest.csv`. Then run:

```bash
python training/validate_dataset.py --manifest /data/arcade-converted/coronary_manifest.csv
```

The structural validator reports that patient-level independence is
unverifiable. After visually reviewing **every generated mask** with
`training/review_masks.py`, training on the official image-level splits
requires the explicit `--allow-image-level-split` flag. The flag is an
acknowledgement of the limitation, not evidence that patient leakage is absent.

The converter accepts polygon segmentations. Crowd/RLE annotations,
unexpected category sets, out-of-bounds polygons, unsafe paths, duplicate
filenames, and image-size mismatches fail closed. Empty annotation lists
create an all-background mask; verify annotation completeness before treating
such frames as negative training examples.

The converter performs geometry conversion only. It does not certify
clinical correctness, patient-level split integrity, or model performance.
