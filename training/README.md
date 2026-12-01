# CORONARY AI — local model training (research only)

This folder trains a TensorFlow Lite model that matches the Android runtime contract:
- Input: one FLOAT32 RGB tensor, NHWC, shape [1, 512, 512, 3], values in [0, 1].
- Output: one FLOAT32 NHWC tensor, shape [1, 512, 512, 3], softmax probabilities for background, vessel lumen, lesion-region proposal.
- Artifact: `.tflite`; no online inference or API key is needed at runtime.

## Important limits

The repository currently has no validated coronary training set and no trained coronary weights. Running this script without a properly labeled dataset will not create a meaningful medical model. The output is a research prototype only, not a diagnostic device, QCA result, or treatment recommendation.

Use only images for which you have documented authorization for research/training. Remove patient identifiers and metadata before training. Do not upload identifiable DICOMs, screenshots, or videos to public repositories, cloud notebooks, or online AI services. Keep the dataset on an access-controlled local workstation. Follow the hospital's approvals, data governance, and applicable law.

## Dataset format

Create a CSV manifest with these columns:

`split,patient_id,image_path,mask_path`

Each row is one image/mask pair. Paths may be absolute or relative to the manifest. Each mask must be a single-channel PNG with pixel values:
- 0 = background
- 1 = vessel lumen
- 2 = lesion-region proposal

Images can be PNG/JPEG. Masks must be created or checked by appropriately qualified annotators. A lesion-region mask is a research annotation, not ground truth stenosis severity.

**Split by patient, never by frame.** All frames from one patient must belong to exactly one of train, val, or test. The script rejects patient leakage between splits. Keep the test split untouched until model selection is complete.

Start with a small, quality-reviewed pilot set to verify the annotation format and pipeline. For a useful model, collect diverse cases, views, acquisition settings, normal anatomy, overlapping vessels, branches, motion, and difficult/ambiguous frames. Have a qualified clinician review labels and disagreements.

## Train and export

Python 3.10/3.11 is recommended. On a machine with a supported TensorFlow build:

```bash
python -m venv .venv
# Windows: .venv\\Scripts\\activate
# Linux/macOS: source .venv/bin/activate
pip install -r training/requirements.txt

python training/train_coronary_unet.py \
  --manifest /secure/data/coronary_manifest.csv \
  --output-dir /secure/model-output/coronary-v0 \
  --epochs 60 \
  --batch-size 4
```

The script saves the best validation checkpoint, exports `coronary_unet.tflite`, computes its SHA-256, and writes a package `manifest.json` with explicit class roles. Copy the complete package into the app's local model import flow only after reviewing the artifact and its metadata.

For a GPU, install the TensorFlow build appropriate for that machine. CPU training works but may be slow. The first run is not a promise of useful accuracy; inspect training curves and patient-level test metrics.

## Evaluation gate before any wider use

1. Confirm patient-level split integrity and label quality.
2. Report per-class Dice/IoU and confusion matrices on the untouched test patients.
3. Inspect overlays for every test case, including failure cases and poor-quality frames.
4. Evaluate across acquisition sites, views, C-arm angles, and image quality.
5. Check calibration and abstention behaviour; low confidence must not become a confident answer.
6. Have independent qualified clinicians review results.
7. Do not claim clinical validity without a prospective, appropriately designed validation study and applicable regulatory review.

The Android app's semantic roles are explicit: `background`, `vessel_lumen`, `lesion_region`. Pixel spacing or a phone-camera image alone does not establish millimetre calibration. Millimetre measurements require an independently verified, same-plane calibration.
