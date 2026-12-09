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
