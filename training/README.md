# CORONARY AI — local model training (research only)

This folder trains a TensorFlow Lite model that matches the Android runtime contract:
- Input: one FLOAT32 RGB tensor, NHWC, shape [1, 512, 512, 3], values in [0, 1].
- Output: one FLOAT32 NHWC tensor, shape [1, 512, 512, 3], softmax probabilities for background, vessel lumen, lesion-region proposal.
- Artifact: `.tflite`; no online inference or API key is needed at runtime.
- Preprocessing: aspect ratio is preserved and the image is center-padded with black pixels, matching the Android frame preprocessor; masks use nearest-neighbor resizing so class IDs are not blended.

## Important limits

The repository currently has no validated coronary training set and no trained coronary weights. Running this script without a properly labeled dataset will not create a meaningful medical model. The output is a research prototype only, not a diagnostic device, QCA result, or treatment recommendation.

Use only images for which you have documented authorization for research/training. Remove patient identifiers and metadata before training. Do not upload identifiable DICOMs, screenshots, or videos to public repositories, cloud notebooks, or online AI services. Keep the dataset on an access-controlled local workstation. Follow the hospital's approvals, data governance, and applicable law.

## Android approved-sample admission (research only)

The Android learning module contains an admission gate for a single de-identified image frame and a clinician-reviewed polygon annotation. It verifies the source SHA-256 and image dimensions, requires an accepted/edited qualified-clinician review and research authorization, rasterizes the polygon into a raw UINT8 mask (0 background, 1 vessel lumen, 2 lesion-region proposal), and stores the frame, mask, manifest, and audit record using the app's Android-Keystore-backed encrypted media format.

Each admission requires a stable pseudonymous `patientGroupToken` (16–64 characters using letters, digits, underscore, or hyphen). The same token must be used for every frame from the same patient so a future export can keep all frames from one patient in a single split. Never use a name, medical-record number, date of birth, or other direct identifier as this token. Generate it through an institution-approved pseudonymization process and keep any mapping separately under institutional controls.

The Android app now has a separate explicit local export workflow described below. The encrypted admission store itself still stores the mask as raw UINT8 bytes; the exporter converts it to grayscale PNG and creates the CSV manifest. The store cannot detect identifiers burned into image pixels; de-identification must be performed and verified before admission.


## Android encrypted-store export

The Android app now includes an explicit local exporter, `ApprovedTrainingDatasetExporter`, which reads admitted encrypted samples and writes a training-ready package under the app-private `noBackupFilesDir`. The caller must pass a new destination directory inside that private root. The exporter:

- Authenticates/decrypts the image, mask, and manifest with the app media store.
- Verifies the decrypted frame SHA-256 against the sample identity and validates image/mask dimensions and class IDs.
- Converts the source frame to PNG and writes masks as PNG grayscale color type 0 (8-bit), preserving values 0, 1, and 2 exactly.
- Requires at least three distinct stable pseudonymous patient-group tokens and assigns whole patients deterministically across train/val/test.
- Produces `manifest.csv` with `split,patient_id,image_path,mask_path` and `mask-review.csv` with every decision initially `unreviewed`.

The export is plaintext, but initially stays under app-private storage. The Android dashboard provides a second, explicit Storage Access Framework action that lets the user choose a destination and writes the package into a ZIP archive. It is not automatically uploaded or shared. Only transfer to an approved, access-controlled workstation or institutional destination. Delete the plaintext app-private export and any temporary copies after controlled transfer/use. Do not copy direct identifiers into patient-group tokens.

Before training, manually review every exported image/mask pair with the desktop review tool. Only accepted decisions are eligible for training. A valid PNG/CSV package or a passing structural validator does not establish that the annotations are anatomically correct or clinically valid.

## Dataset format

> **ARCADE stenosis compatibility warning:** The general dataset format below describes the existing three-class trainer (background, vessel lumen, lesion-region proposal). It is **not** a claim that the ARCADE stenosis subset provides all three classes. ARCADE stenosis annotations are lesion-only (COCO category 26); vessel masks are not supplied. The converter therefore never generates vessel pixels, and `validate_dataset.py` deliberately rejects that lesion-only metadata. Do not feed an ARCADE stenosis-only conversion to the current three-class trainer or invent placeholder vessel labels. The `syntax` and `stenosis` tasks use separate image sets; filename overlap, pixel similarity, or registration does not authorize mask pairing or merging. A dedicated two-class stenosis model/runtime contract would need separate design and validation before training.

Create a CSV manifest with these columns:

`split,patient_id,image_path,mask_path`

Each row is one image/mask pair. Image and mask paths must be relative to the manifest directory and must resolve inside that dataset directory; absolute paths and paths escaping the dataset folder are rejected. Each mask must be a single-channel PNG with pixel values:
- 0 = background
- 1 = vessel lumen
- 2 = lesion-region proposal

Images can be PNG/JPEG. Masks must be created or checked by appropriately qualified annotators. A lesion-region mask is a research annotation, not ground truth stenosis severity.

**Split by patient, never by frame.** All frames from one patient must belong to exactly one of train, val, or test. The script rejects patient leakage between splits. Keep the test split untouched until model selection is complete.

Start with a small, quality-reviewed pilot set to verify the annotation format and pipeline. For a useful model, collect diverse cases, views, acquisition settings, normal anatomy, overlapping vessels, branches, motion, and difficult/ambiguous frames. Have a qualified clinician review labels and disagreements.

## Local mask annotation and dataset checks

The optional desktop annotator uses Tkinter and Pillow. It reads image files from a local folder and saves grayscale PNG masks locally; it does not upload data.

```bash
python training/annotate_masks.py --images /secure/data/frames --masks /secure/data/masks
```

Annotate each frame with the keyboard shortcuts shown in the window: 1 = background/erase, 2 = vessel lumen, 3 = lesion-region proposal. Save each mask before moving on. Use only de-identified, authorized frames and have labels reviewed by a qualified clinician.

Build the CSV manifest using paths relative to the manifest directory (for example, `frames/frame_001.png` and `masks/frame_001.png`). Keep both folders under the same dataset directory as the CSV. The validator rejects absolute paths and any path that resolves outside that directory. Then run the structural validator before training:

```bash
python training/validate_dataset.py --manifest /secure/data/coronary_manifest.csv --report /secure/data/dataset-validation.json
```

The validator checks file readability, image/mask dimensions, grayscale mask format, allowed label values, duplicate paths, non-empty splits, and patient-level split leakage. It warns when a mask has no lumen or lesion pixels. A passing report verifies file structure only; it does not establish that the annotations are anatomically correct.


### Side-by-side annotation review

After annotating and before training, review each image beside its mask. The reviewer lets you toggle the overlay and show/hide lumen and lesion labels independently. Mark each pair as accepted or needing rework; decisions are saved locally in a CSV and can be resumed later.

```bash
python training/review_masks.py \
  --manifest /secure/data/coronary_manifest.csv \
  --review-log /secure/data/mask-review.csv
```

Keyboard shortcuts: A = accept, R = needs rework, U = clear decision, Left/Right = navigate, O = toggle overlay, 1 = toggle lumen, 2 = toggle lesion, Ctrl+S = save review log. This is a visual quality-control aid, not proof of clinical annotation correctness. Have a qualified clinician review the final labels.


## Synthetic software smoke test (no real patient data)

Before using any real dataset, you can test the file-generation and structural-validation path with artificial geometric drawings. These are **not angiograms**, are not anatomically representative, and must never be used to train a model or claim performance.

```bash
python training/smoke_test_data_pipeline.py
```

The smoke test creates a temporary dataset, validates 12 image/mask pairs, checks patient-level split separation, and verifies the review-log structure. It does not require TensorFlow. The temporary dataset is removed when the test finishes. It does not test the desktop GUI, neural-network training, TFLite conversion, or clinical validity.

To create a persistent demo folder for manually opening the reviewer, run:

```bash
python training/make_synthetic_demo.py --output-dir /secure/coronary-synthetic-demo
python training/review_masks.py --manifest /secure/coronary-synthetic-demo/coronary_manifest.csv
```

Do not pass this synthetic demo manifest to the training command.

## Expert-reviewed complication dataset (research only)

The separate complication dataset validator accepts one CSV row per independent expert assessment. It is intentionally separate from the three-class vessel/lesion segmentation manifest: a segmentation mask is not a dissection, perforation, or myocardial-bridge label.

Required columns are:
`case_id,patient_group_id,split,source_id,source_sha256,source_mode,view_id,vessel_segment_id,complication_type,frame_indices,reviewer_id,reviewer_discipline,label,reviewed_at_epoch_ms,evidence_boxes_json,temporal_evidence_json,rationale_code,deidentified,governance_reference`.

Allowed complication types are `dissection`, `perforation`, and `myocardial_bridge`; labels are `present`, `absent`, and `indeterminate`. Use `still_image` or `cine_sequence` for source mode. Perforation and myocardial-bridge records require Cine with at least two source frames. Every positive assessment must include at least one normalized source-frame evidence box in `evidence_boxes_json`, for example:

```json
[{"frame_index":10,"x_min":0.12,"y_min":0.25,"x_max":0.38,"y_max":0.61}]
```

Coordinates are normalized to [0,1] and must identify a frame listed in `frame_indices`. The `temporal_evidence_json` column stores controlled frame-phase and event evidence. Positive perforation labels require `extravascular_contrast_evidence: true`; positive myocardial-bridge labels require both systolic and diastolic frame labels plus `systolic_compression_evidence: true` and `diastolic_release_evidence: true`. Reviewer identifiers and patient-group identifiers must be pseudonymous. Do not include names, medical-record numbers, dates of birth, free-text clinical notes, or identifying metadata. The manifest requires a governance approval/consent/waiver reference and a de-identification flag; these fields do not themselves prove that authorization is valid.

Run the structural validator:

```bash
python training/validate_complication_dataset.py \\
  --manifest /secure/data/complication_annotations.csv \\
  --report /secure/data/complication-validation.json \\
  --export-manifest /secure/data/export-manifest.json
```

The validator checks independent reviewer identities, evidence-box geometry, source provenance consistency, case and patient-level split leakage, minimum review consensus, and required splits. Disagreements without adjudication are reported and are not counted as consensus training targets. To carry an Android third-reviewer adjudication into the CSV, add an optional `adjudication_json` column and repeat the same JSON object on every assessment row for that case. The object must contain exactly `adjudicator_id`, `final_label`, `reviewed_at_epoch_ms`, `rationale_code`, `evidence_boxes`, and `temporal_evidence`. The adjudicator key must be pseudonymous and distinct from every initial reviewer; adjudication is accepted only when at least two initial reviews disagree and its timestamp is later than every initial assessment. Positive final labels require localized evidence boxes and the same complication-specific temporal evidence as an ordinary positive assessment. For example, a positive perforation adjudication must include `extravascular_contrast_evidence: true`; a positive myocardial-bridge adjudication must include systolic and diastolic phase labels plus compression and release evidence. The adjudicated outcome remains explicitly distinguishable from ordinary two-reviewer consensus in `consensusOutcomeCounts`. The JSON report summarizes case counts by complication type and split, assessment labels, and source modes. It also reports `consensusEligibleCaseCountsByComplicationAndSplit` and `consensusEligibleLabelCountsByComplicationAndSplit` so missing positive/negative targets in any complication/split are visible before training. Only cases with structurally valid independent reviews and valid adjudication chronology/identity are counted as eligible; an invalid adjudication is never silently treated as a training target. These aggregate counts expose class imbalance but do not establish that each class has enough representative examples. Split-leakage diagnostics intentionally do not echo pseudonymous patient-group keys into CI logs or reports. Android export: call `ComplicationDatasetCsvExporter.export(cases)` with validated `ComplicationDatasetCase` records. The exporter writes one CSV row per independent assessment, repeats the same optional `adjudication_json` on each row for a case, maps Android `VALIDATION` to the Python `val` split token, quotes CSV fields, and emits annotation metadata only (no image bytes or DICOM headers). It refuses invalid cases and patient-level split leakage. The caller must ensure every key is pseudonymous and that the source assets are de-identified and covered by the documented governance approval. For a versioned integrity sidecar, call `ComplicationDatasetCsvExporter.exportBundle(cases)`: it returns the CSV plus a JSON manifest with schema versions, exact CSV byte length and SHA-256, aggregate case/consensus counts by complication and split, and explicit metadata-only/research-only flags. The manifest deliberately omits patient, reviewer, and source keys. It records that de-identification has not been independently verified by the exporter; caller-supplied pseudonyms and source pixels still require institutional review. The SHA-256 detects accidental file changes; it is not a digital signature and does not prove provenance or authorization.

When the CSV came from Android `exportBundle`, pass its `export-manifest.json` sidecar with `--export-manifest`. The validator checks schema versions, filename, byte length, and SHA-256 against the exact CSV bytes, and rejects modified or mismatched files. This checksum is not a digital signature and cannot prove source provenance, authorization, pixel-level de-identification, or clinical correctness. A passing report is structural only; it does not prove annotation correctness, model performance, or clinical validity. Do not commit patient data or real manifests to this repository. To create a shareable research bundle after validation, run `python training/package_complication_dataset.py --csv /secure/data/complication-annotations.csv --export-manifest /secure/data/export-manifest.json --output /secure/data/complication-research-bundle.zip`. The packager re-runs structural and checksum validation and fails closed on any issue. Its ZIP contains only the CSV, export sidecar, generated validation report, and a checksum index; it does not include angiography images, DICOM files, or model weights. The package is research metadata only and is not a clinically deployable model.

## Complication frame index (research preparation only)

The expert-reviewed complication CSV contains labels and normalized evidence boxes, but it does not contain source images. Before any future sequence-model experiment, build a local frame index that links each consensus-eligible case to the exact de-identified source asset and its reviewed source-frame files. The index builder does not copy images, generate masks, train a model, infer a diagnosis, or establish clinical validity.

Create an **institution-controlled local** `assets.json` with this exact schema (all paths are relative to one secure dataset root):

```json
{
  "schema": "coronary-ai.complication-frame-assets",
  "version": 1,
  "assets": [
    {
      "case_id": "pseudonymous-case-key",
      "source_id": "pseudonymous-source-key",
      "source_sha256": "64-lowercase-hex-characters",
      "source_path": "sources/source-file.dcm",
      "frames": [
        {
          "frame_index": 12,
          "path": "frames/case-frame-12.png",
          "sha256": "64-lowercase-hex-characters"
        },
        {
          "frame_index": 18,
          "path": "frames/case-frame-18.png",
          "sha256": "64-lowercase-hex-characters"
        }
      ]
    }
  ]
}
```

The source hash must match the source SHA-256 in the expert annotation CSV. Each extracted frame must be a readable PNG/JPEG whose SHA-256 matches the inventory. Frame indices must exactly match the case's selected source-frame indices. The builder rejects missing/extra cases, path traversal, symlink escapes, changed files, inconsistent provenance, invalid expert consensus, and any annotation CSV or Android sidecar that fails structural/integrity validation.

Run it locally:

```bash
python training/build_complication_frame_index.py \
  --csv /secure/data/complication-annotations.csv \
  --export-manifest /secure/data/export-manifest.json \
  --assets-json /secure/data/assets.json \
  --dataset-root /secure/data/deidentified-assets \
  --output-jsonl /secure/data/complication-frame-index.jsonl \
  --output-manifest /secure/data/complication-frame-index-manifest.json
```

The JSONL contains one record per consensus-eligible case, retains independent reviewer evidence separately (it does not merge reviewer boxes into fabricated ground truth), preserves patient-level split assignment, and stores relative frame paths plus hashes and dimensions. It contains metadata and local file references only; source image bytes are not copied. Keep the assets inventory and generated index inside the approved secure environment. Do not commit them to GitHub or upload identifiable images to cloud services.

**Important:** normalized bounding boxes are not pixel masks. This index is a provenance-checked input-preparation step for later sequence-level research, not a trained dissection/perforation/myocardial-bridge detector. Model design, independent training, patient-level evaluation, external validation, and specialist review remain separate future gates.

## Train and export

Python 3.10/3.11 is recommended. On a machine with a supported TensorFlow build:

```bash
python -m venv .venv
# Windows: .venv\\Scripts\\activate
# Linux/macOS: source .venv/bin/activate
pip install -r training/requirements.txt

python training/train_coronary_unet.py \
  --manifest /secure/data/coronary_manifest.csv \
  --review-log /secure/data/mask-review.csv \
  --output-dir /secure/model-output/coronary-v0 \
  --epochs 60 \
  --batch-size 4
```

The training command requires the review CSV produced by `review_masks.py`. Every manifest image must have a matching image/mask entry marked `accepted`; missing, rejected, unreviewed, mismatched, or out-of-dataset paths block training. The script saves the best validation checkpoint, exports `coronary_unet.tflite`, computes its SHA-256, and writes a package `manifest.json` with explicit class roles. Copy the complete package into the app's local model import flow only after reviewing the artifact and its metadata.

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


## Complication model evaluation harness (research only)

After a real model has been trained and frozen, evaluate exactly one probability per consensus-eligible test case using the provenance-checked frame-index JSONL. Do not tune thresholds on the test set. Thresholds must be selected and recorded using the validation split before opening test results. Predictions CSV columns are exactly: `case_id,complication_type,model_version,probability`. The evaluator requires complete one-to-one coverage of test cases, one model version, probabilities in [0,1], matching complication types, and patient-level split isolation. It rejects validation/train predictions and duplicate or missing case predictions.

Example (replace threshold values with values selected on the validation split and recorded before test evaluation):

```bash
python training/evaluate_complication_models.py \
  --frame-index /secure/data/complication-frame-index.jsonl \
  --predictions /secure/evaluation/frozen-model-test-predictions.csv \
  --output /secure/evaluation/test-report.json \
  --dissection-threshold 0.50 \
  --perforation-threshold 0.50 \
  --myocardial-bridge-threshold 0.50 \
  --abstain-low 0.35 \
  --abstain-high 0.65
```

The report includes per-complication confusion matrix, sensitivity, specificity, PPV, NPV, accuracy, balanced accuracy, F1, AUROC, AUPRC, Brier score, reliability-bin summaries, abstention count, coverage, and selective accuracy. The abstention band is fixed before evaluation; cases inside the inclusive band are abstained, not silently classified. Metrics are descriptive and may be undefined when the test set lacks positive or negative examples. The report also includes deterministic 95% percentile intervals from 1,000 patient-cluster bootstrap replicates (seed 20261215); cases are resampled by patient group, never as independent frames. Intervals are omitted when fewer than two patient groups are available, and individual metrics may have fewer valid replicates when a resample contains only one class. These small-sample intervals are descriptive research summaries, not evidence of clinical performance. This evaluator does not train a model or tune thresholds. Its report is explicitly research-only and forbids treatment recommendations. Keep prediction files and generated reports in the approved secure environment; never commit patient-level data or identifiers.


## Expert polygon annotations for complication segmentation (research only)

The earlier annotation workflow stores normalized evidence boxes. A box is useful for localization but is **not** a pixel-level segmentation target. For a future segmentation experiment, this PR adds a separate JSONL polygon-annotation contract. Each record describes one expert's annotation of one selected source frame. Keep the JSONL, source files, and any derived raster masks inside the institution-approved secure environment.

Each line has exactly these fields:

```json
{
  "schema": "coronary-ai.complication-polygon-annotations",
  "version": 1,
  "case_id": "pseudonymous-case-key",
  "patient_group_id": "pseudonymous-patient-key",
  "split": "train",
  "complication_type": "dissection",
  "source_id": "pseudonymous-source-key",
  "source_sha256": "64-lowercase-hex-characters",
  "source_mode": "still_image",
  "frame_index": 3,
  "reviewer_id": "pseudonymous-reviewer-key",
  "reviewer_discipline": "interventional_cardiology",
  "label": "present",
  "polygons": [
    {
      "region": "intimal_flap",
      "points": [[0.10, 0.10], [0.80, 0.10], [0.70, 0.60], [0.20, 0.80]]
    }
  ],
  "reviewed_at_epoch_ms": 1760000000000,
  "governance_reference": "IRB-APPROVAL-REFERENCE",
  "deidentified": true
}
```

Coordinates are normalized to the original source frame, with x and y in [0,1]. Polygons must have at least three unique finite vertices, positive area, and no self-intersections. Allowed region labels are complication-specific: dissection (`intimal_flap`, `false_lumen`, `dissection_extent`); perforation (`extravascular_contrast`); myocardial bridge (`bridged_segment`, `systolic_compression`, `diastolic_release`). Perforation and myocardial-bridge records require Cine mode.

Validate locally:

```bash
python training/validate_complication_polygon_annotations.py \
  --annotations /secure/data/complication-polygons.jsonl \
  --report /secure/reports/complication-polygon-validation.json
```

A frame is eligible for a research target only when at least two distinct reviewers provide the same non-indeterminate case/frame label and provenance agrees. Disagreement and insufficient review remain unresolved; the validator never merges expert polygons into synthetic ground truth. The validator does not rasterize masks, infer disease, train models, or establish clinical validity. Pixel-mask generation must be a separate reviewed step that preserves each expert's original contour and source-frame provenance.


## Independent expert polygon-to-mask rasterization (research only)

The polygon validator checks expert contours but does not create pixel masks. This separate local utility rasterizes each eligible expert's polygons into independent grayscale PNG masks. It never averages contours, performs majority voting, merges reviewers' shapes, copies source images, infers pathology, or trains a model.

The frame inventory uses the same local-only asset schema as the frame-index builder: `coronary-ai.complication-frame-assets` version 1. Each case entry contains `case_id`, `source_id`, `source_sha256`, `source_path`, and `frames`; each frame contains `frame_index`, `path`, and `sha256`. Paths are relative to the supplied dataset root. Source and frame hashes are checked before rasterization, and PNG/JPEG frame dimensions define the output mask dimensions.

Only a case/frame with at least two distinct reviewers in agreement on a non-indeterminate label is rasterized. Each expert remains separate. For a positive label, a separate binary mask is created for each reviewer and polygon region; polygons of the same region from the same reviewer are filled into that reviewer's region mask. An agreed absent label creates a zero-valued negative mask for each reviewer. Disagreement and insufficient review are skipped, not resolved by the utility.

Example (all paths are local and must remain in the approved secure environment):

```bash
python training/rasterize_complication_expert_masks.py \
  --annotations /secure/data/complication-polygons.jsonl \
  --frame-inventory /secure/data/complication-frame-assets.json \
  --dataset-root /secure/data/source-assets \
  --output-dir /secure/derived/expert-masks \
  --manifest /secure/derived/expert-mask-manifest.json
```

The manifest records each pseudonymous case/reviewer, source-frame provenance, mask dimensions, and SHA-256. Output filenames are opaque hashes rather than patient or reviewer keys. Keep the manifest, masks, inventory, annotations, and original images out of GitHub. These masks are research targets only; a qualified reviewer must inspect overlays and verify coordinate conventions before any training. The utility does not establish clinical validity.


## Independent expert-mask manifest validation (research only)

After rasterization, independently validate the mask files before any overlay review or model-preparation step. The validator re-checks the exact manifest schema, unique case/frame/reviewer/region identities, source and frame SHA-256 values against the local frame inventory, source-frame dimensions, each mask's SHA-256, PNG grayscale mode, exact binary pixel values (0 and 255 only), and absent/present label consistency. It rejects unsafe paths, missing assets, changed files, duplicate mask identities, and patient- or case-level split leakage. The report contains aggregate counts only and does not echo pseudonymous case, patient, source, or reviewer keys.

Run only inside the approved secure local environment:

```bash
python training/validate_complication_expert_mask_manifest.py \\
  --manifest /secure/derived/expert-mask-manifest.json \\
  --frame-inventory /secure/data/complication-frame-assets.json \\
  --dataset-root /secure/data/source-assets \\
  --mask-root /secure/derived/expert-masks \\
  --report /secure/reports/expert-mask-validation.json
```

A successful report establishes structural and checksum consistency only. It does not prove that the experts' contours are clinically correct, that source data are authorized or fully de-identified, or that a model trained on the masks will perform safely. Inspect overlays independently with qualified reviewers. Keep all real images, inventories, manifests, masks, and reports outside GitHub.


## Independent expert-mask overlay review (research only)

After the mask manifest passes independent integrity validation, render one overlay per expert mask for visual review. The renderer re-runs the complete manifest/source/frame/mask validation before producing any output, then overlays only that single mask on its exact source frame. It never combines reviewers, changes labels, adjudicates disagreement, or modifies source images or masks. Output filenames are opaque hashes; the sidecar records checksum and dimension provenance without echoing pseudonymous patient or reviewer keys.

Run locally in the approved secure environment:

```bash
python training/render_complication_mask_overlays.py \\
  --manifest /secure/derived/expert-mask-manifest.json \\
  --frame-inventory /secure/data/complication-frame-assets.json \\
  --dataset-root /secure/data/source-assets \\
  --mask-root /secure/derived/expert-masks \\
  --output-dir /secure/derived/expert-mask-overlays
```

Open each PNG separately and have qualified reviewers verify the contour against the original frame and coordinate convention. The overlay is a visualization aid, not a diagnosis or a consensus contour. Source pixels and overlays may contain sensitive information; keep all outputs inside the approved secure environment and never commit them to GitHub.


## Region-specific complication segmentation index (research only)

The expert-mask manifest stores each reviewer independently. Before a model-training run, create a region-specific JSONL index with the script training/build_complication_segmentation_index.py. It first re-runs the independent mask/source/frame integrity validator. It selects only positive masks for the exact requested region and agreed-absent (__negative__) masks for the same complication, mapping the latter to an all-zero target for that region. A present complication case that lacks the requested region is omitted; it is never silently converted into a negative example. Reviewer masks remain separate rows and are never averaged or merged.

Supported region targets:

- Dissection: intimal_flap, false_lumen, dissection_extent
- Perforation: extravascular_contrast
- Myocardial bridge: bridged_segment, systolic_compression, diastolic_release

Example, executed only in the approved secure local environment:

```bash
python training/build_complication_segmentation_index.py \
  --mask-manifest /secure/derived/expert-mask-manifest.json \
  --frame-inventory /secure/data/complication-frame-assets.json \
  --dataset-root /secure/data/source-assets \
  --mask-root /secure/derived/expert-masks \
  --complication-type dissection \
  --region intimal_flap \
  --output-jsonl /secure/derived/dissection-intimal-flap-index.jsonl \
  --report /secure/reports/dissection-intimal-flap-index-report.json
```


The training split must contain both exact-region positive masks and agreed-absent masks. Validation and test counts are reported independently; they must remain patient-disjoint from training. The JSONL contains pseudonymous case/patient/reviewer keys and local relative paths, so it is sensitive research metadata and must not be committed to GitHub. This builder prepares a data index only; it does not train a model, infer a complication, estimate diagnostic performance, or establish clinical validity. Each region is a separate task; a region model must not be presented as a complete complication detector.


## Research-only binary complication-region segmentation trainer

A separate U-Net trainer is provided for one exact complication/region pair per run. It is not a complete detector for a complication. Example targets include dissection/intimal_flap, perforation/extravascular_contrast, and myocardial_bridge/bridged_segment. Train each region as a separately versioned research model; do not combine the region outputs into a clinical diagnosis without a separately validated system.

The trainer validates the region-index JSONL before training: exact schema, task identity, patient/case split isolation, unique reviewer-mask identities, local path containment, original source DICOM, source-frame, and mask SHA-256 values, matching dimensions, grayscale PNG masks, binary pixel values, and present/absent mask consistency. Every train/validation/test split must contain both present and absent targets and at least two distinct patient groups. It uses patient-disjoint splits, keeps reviewer masks separate, selects the probability threshold on validation data only, and evaluates the held-out test split once. Bootstrap intervals resample patient groups, not individual frames or reviewer masks.

Install dependencies in the approved local environment:

\`\`\`bash
python -m venv .venv
# Windows: .venv\\\\Scripts\\\\activate
# Linux/macOS: source .venv/bin/activate
pip install -r training/requirements.txt
\`\`\`

Example for one dissection subregion:

\`\`\`bash
python training/train_complication_region_segmenter.py \\\\
  --index /secure/derived/dissection-intimal-flap-index.jsonl \\\\
  --dataset-root /secure/data/source-assets \\\\
  --mask-root /secure/derived/expert-masks \\\\
  --complication-type dissection \\\\
  --region intimal_flap \\\\
  --output-dir /secure/model-output/dissection-intimal-flap-v0 \\\\
  --model-version dissection-intimal-flap-v0.1 \\\\
  --epochs 60 \\\\
  --batch-size 2 \\\\
  --image-size 512 \\\\
  --learning-rate 0.0001
\`\`\`

The run exports a Keras model, a TensorFlow Lite artifact, a SHA-256 model manifest, and a research evaluation report. The threshold is chosen on validation pixels before test evaluation. The report includes held-out test pixel Dice, sensitivity, specificity, precision, and patient-cluster bootstrap uncertainty. Reviewer masks are correlated observations; the number of masks must not be presented as the number of independent patients.

This script has not been run on the user's real angiography data. CI tests exercise only synthetic images and masks. A successful synthetic test or training run does not establish clinical validity, sensitivity to rare events, external generalization, or regulatory readiness. Do not use the model for diagnosis, PCI/CABG decisions, stent sizing, or treatment recommendations. Real training requires approved de-identified data, independent specialist annotation/overlay review, sufficient patient-level sample sizes, external validation, and appropriate clinical/regulatory oversight. Keep all source images, indexes, masks, checkpoints, and reports in the approved secure environment; never commit them to GitHub.
