# Coronary AI — Model Contract Gap Analysis and Integration Decision

**Status:** Architecture decision / research-only engineering plan  
**Baseline:** `main` at commit `911c4a770422bf8f38b2cc6e9580a1a294ed7c0f`  
**Related work:** PR #13 (`feature/local-model-package-contract`), PR #14 (`feature/teacher-student-learning-pipeline`)

## Executive decision

Do not merge PR #13 or PR #14 into `main` as-is. Do not connect the current three-class training artifact to the anatomy-label contract and describe it as LAD/LCX/RCA localization. First establish one versioned end-to-end model contract and prove preprocessing parity with golden-image tests.

PR #13 is a large cumulative branch that is currently divergent from `main` and marked non-mergeable. PR #14 is stacked on PR #13. These branches must be reviewed and selectively ported from a clean branch based on `main`, rather than merged blindly.

## Verified current state

- The Android build on `main` succeeded in GitHub Actions run [48248395502](https://github.com/topaltopalchi-ship-it/coronary-ai/actions/runs/48248395502).
- That run was triggered by `push`; the manual draft-release step was skipped. It proves APK compilation only, not APK publication.
- PR #13 currently reports 519 commits ahead and 87 behind `main`, with merge base `b32fd600838a614a859f448d2567a67df6974ce6`; GitHub reports it as `dirty` / not mergeable.
- PR #14 is a draft stacked on PR #13, not directly on `main`.
- The PR #13 branch contains an anatomy channel contract requiring BACKGROUND, LAD, LCX, and RCA (with optional OTHER/UNCERTAIN).
- The PR #14 training pipeline defines exactly three mutually exclusive mask classes: background, vessel_lumen, and lesion_region. Its TFLite export declares one output tensor with shape `[1,H,W,3]`.
- The Android runtime in PR #13 currently requires exactly one input and one output tensor.
- The current anatomy contract validates declared channel names and tensor shape. It does not infer coronary anatomy from pixels.

## Contract incompatibilities

### 1. Three-class mask cannot identify coronary territories

The current training labels are:
- 0: background
- 1: vessel lumen
- 2: lesion-region proposal

These labels do not distinguish LAD, LCX, RCA, left main, branches, or uncertain anatomy. A model trained with these labels cannot truthfully produce vessel-specific localization.

The separate anatomy label contract expects at least:
- BACKGROUND
- LAD
- LCX
- RCA

Passing a three-class tensor into that contract must be rejected, not reinterpreted.

### 2. Lesion and vessel anatomy should not be forced into one mutually exclusive mask

A lesion proposal can spatially overlap a vessel territory. A single softmax class per pixel forces the model to choose either a vessel label or lesion label, losing that overlap.

Recommended research architecture for a future model version:
- **Anatomy head:** mutually exclusive per-pixel classes BACKGROUND, LAD, LCX, RCA, OTHER, UNCERTAIN.
- **Lesion head:** independent per-pixel lesion-proposal probability (sigmoid), allowed to overlap anatomy.
- Optional later heads (e.g. lumen boundary or centerline) must be separately versioned and validated.

This is a proposed design, not an implemented or validated model.

### 3. Android runtime currently supports one output only

The current TensorFlow Lite adapter explicitly requires one input and one output. A two-head model requires:
- a versioned multi-output manifest schema;
- runtime validation of every output tensor name, shape, dtype, and semantics;
- safe output-buffer handling;
- model-package tests for missing, reordered, or incompatible outputs;
- post-processing that never guesses output order.

Do not ship a multi-head artifact until this contract is implemented and tested end to end.

### 4. Preprocessing parity is conceptual, not yet proven pixel-equivalent

Training uses TensorFlow `resize_with_pad` with bilinear interpolation and antialiasing. Android uses a Canvas/Bitmap resize path with filtered bitmap drawing and integer-sized centered padding. Both preserve aspect ratio and use black padding, but their rounding, interpolation, and antialiasing may differ.

Required before model deployment:
- define one canonical preprocessing specification (RGB conversion, orientation/rotation, resize rounding, interpolation, pad placement/value, normalization);
- create fixed de-identified test images with expected tensors;
- compare Android and Python output tensors using declared tolerances;
- include portrait, landscape, odd dimensions, grayscale source, and extreme aspect ratios;
- fail model-package acceptance when preprocessing contract versions do not match.

### 5. Data and metrics requirements

- Keep patient-level train/validation/test separation; never split frames from one patient across splits.
- Preserve clinician review and documented authorization gates.
- Report per-class Dice and IoU, sensitivity/recall, precision, false-positive burden, and patient-level confidence intervals where appropriate.
- Evaluate lesion localization separately from anatomy segmentation.
- Keep a locked independent test cohort and, later, external-site validation.
- Segmentation Dice is not patient-level diagnostic accuracy, stenosis grading accuracy, or proof of exact lesion localization.

## Safe integration sequence

1. Keep PR #13 and PR #14 unmerged while their branch history and dependencies are reviewed.
2. Build a clean integration branch from the latest `main`.
3. Port the smallest dependency-complete Android foundation and add focused tests.
4. Port the single-output runtime/package contract only after checking all manifest fields and model identity/version handling.
5. Add preprocessing golden tests and establish exact/toleranced parity.
6. Implement and test a versioned multi-output TFLite contract before any two-head model is considered.
7. Update the dataset format and trainer to produce independent anatomy and lesion targets with clinician-reviewed annotations.
8. Export a model package, run structural checks, then evaluate on a locked patient-separated test cohort.
9. Only after independent technical and clinical validation should any clinical-use or diagnostic-performance claims be considered.

## Explicit non-claims

This document does not assert that:
- a trained coronary model is currently included in the repository;
- LAD/LCX/RCA are automatically distinguished by the existing three-class model;
- lesion location or stenosis percentage is clinically validated;
- a successful Android build demonstrates model accuracy;
- a reported project-level 51% result has been independently reproduced.

All current model outputs and image-derived measurements remain research-only and require qualified specialist review.


## Additional review findings: orientation, DICOM display mapping, and augmentation

### 6. Rotation metadata is not applied by the model preprocessor

The Android preprocessor receives `FrameProvenance.rotationDegrees` but the current implementation does not rotate the bitmap before producing RGB tensor values. This may be correct only when every upstream decoder has already normalized orientation. That invariant is not currently proven by the inspected media contracts and tests.

Before inference, define whether orientation is normalized upstream or in the preprocessor. Reject unsupported rotation values and test 0/90/180/270-degree cases with asymmetric golden images. Preserve original source dimensions and record both source and model-frame orientation in provenance. Never silently rotate a frame based on an unverified assumption.

### 7. DICOM pixel-to-preview conversion is a separate preprocessing stage

The native DICOM reader returns original monochrome pixel samples. A separate grayscale transform applies rescale and window/VOI mapping for technical preview. The model input path must explicitly document which pixel representation it consumes:
- raw stored samples;
- modality-transformed values; or
- VOI/windowed display pixels.

Training images must be generated using the same defined representation. Otherwise, identical DICOM frames may produce materially different model tensors depending on how they were exported for training. Current inspection does not establish this end-to-end equivalence.

### 8. Horizontal-flip augmentation needs anatomy-aware handling

The current three-class trainer horizontally flips images and masks together. For generic lumen/lesion masks this preserves pixel-mask alignment, but once labels encode named coronary territories, a horizontal flip can change the anatomical meaning of left/right structures while leaving class IDs unchanged.

For an anatomy-labelled head, either:
- disable flips that change anatomical laterality; or
- implement a formally reviewed label-remapping transform and test it on annotated examples.

Do not reuse the existing flip augmentation unchanged for LAD/LCX/RCA training.

### Required golden-test matrix

The preprocessing acceptance suite should include:
- asymmetric orientation markers for 0/90/180/270-degree rotations;
- portrait and landscape images with odd and even dimensions;
- grayscale DICOM-derived preview and RGB image inputs;
- MONOCHROME1 and MONOCHROME2 handling where supported;
- explicit tests for rescale slope/intercept and windowing configuration;
- black-padding boundaries and exact output tensor channel order;
- pixel/tensor comparison between Python training preprocessing and Android inference preprocessing with documented tolerances.

These are engineering acceptance requirements; no current parity claim is made.


## Integration review of the earliest stacked application PR

PR #2 (`feature/offline-media-ingestion`) is also not safe to merge directly:
- It contains 30 changed files and 1,623 additions, and GitHub reports the branch as dirty.
- Its base points to the same old merge base as the later cumulative chain; it is 45 commits ahead and 87 commits behind the current `main`.
- Its `MainActivity.kt` replaces the current `main` scanner screen with a larger workflow that includes manual catheter calibration and manual vessel-pixel measurement. It explicitly states that automatic vessel-boundary detection is not implemented in that version.
- Its Gradle setup adds Room, SQLCipher, KSP, and further Android dependencies; these need a dependency and security review before selective porting.
- The current `main` manifest marks camera hardware as required, while PR #2 marks it optional. This is a product-compatibility decision and must not be changed accidentally during a port.

The current `main` screen itself is still a camera capture prototype: its capture callback reports that medical analysis is not performed. The successful Android build therefore confirms a buildable prototype, not an operational AI analysis application.

No GitHub Release currently exists in the repository. The manual draft-release workflow has not yet been exercised. The APK delivery route remains unverified until a manual workflow run creates a draft release with an APK asset.

## Current integration decision

Do not merge PR #2, #13, or #14 directly. Start any future implementation branch from the current `main` SHA and port a single cohesive feature at a time, retaining the current app's behavior until the replacement is compiled and tested. First port candidates should be independent domain contracts and unit tests, not the full replacement `MainActivity` or the whole cumulative PR stack.


## Latest CI and branch-status refresh (2026-12-09)

- PR #13 head: `963e002bde2ffff37bb3e3bca70fcd3c55bffa5f`; compared with current `main`, the branch is still divergent (519 commits ahead, 87 behind) and GitHub reports the PR as not mergeable. It remains draft and must not be merged as-is.
- PR #13 Android CI run [46585260049](https://github.com/topaltopalchi-ship-it/coronary-ai/actions/runs/46585260049): unit tests and debug APK job passed; Android instrumentation job failed while resolving `com.google.code.findbugs:jsr305:3.0.2` because Maven Central returned HTTP 429 Too Many Requests. This is an external dependency-resolution failure, not evidence that the instrumentation tests themselves passed or failed.
- The PR #13 workflow still uploads the debug APK and diagnostic artifacts with seven-day retention. This is separate from the current `main` APK workflow, which no longer relies on Actions artifacts. Do not treat PR #13's workflow as the approved release path.
- PR #14 remains stacked on PR #13 and cannot be evaluated for integration independently until its parent is reconciled.
- PR #17 documentation branch is three commits ahead of current `main` with no behind commits; it remains documentation-only and does not change application behavior.

The HTTP 429 may be transient. A later successful retry is required before claiming that the instrumentation suite passed. Regardless of CI status, the preprocessor's current test coverage still does not establish rotation handling or Python/Android tensor parity.
