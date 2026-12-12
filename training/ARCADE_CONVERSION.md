# ARCADE stenosis COCO conversion

This converter is for `arcade/stenosis/{train,val,test}` only. It maps the
ARCADE stenosis COCO category IDs to the Android/training three-class mask
contract:

- `0`: background
- `1`: vessel segments (COCO category IDs 1–25)
- `2`: stenosis lesion (COCO category ID 26)

It is **not** for `arcade/syntax`. The ARCADE dataset paper documents the
COCO JSON structure and the separate `syntax` and `stenosis` tasks:
https://doi.org/10.1038/s41597-023-02871-z

## Patient identity safety gate

The source COCO JSON does not itself provide a verified patient identifier
field. The converter therefore requires a separately verified CSV mapping
with columns `file_name,patient_id`. It refuses to guess patient IDs from
frame names or image IDs. Until the mapping exists and is checked, the
training manifest cannot be produced. This is intentional: patient-level
train/validation/test leakage must not be hidden.

## Example

For each split, prepare a patient map CSV with one exact COCO `file_name`
per image and its verified patient ID, then run:

```bash
python training/convert_arcade_coco.py \
  --coco-json /data/arcade/stenosis/train/annotations/train.json \
  --image-dir /data/arcade/stenosis/train/images \
  --patient-map /data/arcade/patient-map-train.csv \
  --output-dir /data/arcade-converted/train \
  --split train
```

Repeat for `val` and `test`, using each split's own COCO JSON, image
directory, patient map, and output directory. Merge the three generated
`coronary_manifest.csv` files only after checking that patient IDs do not
overlap across splits. Then run `training/validate_dataset.py` against the
merged manifest (with paths rooted consistently).

The converter accepts polygon segmentations. Crowd/RLE annotations,
unexpected category sets, out-of-bounds polygons, image-size mismatches,
duplicate filenames, and incomplete patient maps fail closed. Empty
annotation lists create an all-background mask; verify that this matches the
official annotation completeness policy before treating such frames as
negative training examples.

The converter performs geometry conversion only. It does not certify
clinical correctness, patient-level split integrity, or model performance.
Every generated mask still requires visual quality review.
