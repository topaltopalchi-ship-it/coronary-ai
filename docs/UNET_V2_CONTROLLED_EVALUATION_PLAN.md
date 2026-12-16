# U-Net V2 controlled evaluation plan

## Purpose
Compare the existing baseline U-Net with `UNetV2_GroupNorm` without changing the production/default branch or claiming clinical performance.

## Hard prerequisites
1. The dataset audit must pass the fail-closed gate.
2. The manifest must map every image to one non-empty patient/subject identifier.
3. No patient may occur in more than one of train, validation, and test.
4. Cross-split exact and near-duplicate candidates must be resolved from source records, not deleted automatically.
5. Mask provenance and annotation meaning must be documented. A technical pairing pass does not establish clinical correctness.

## First controlled comparison
- Freeze one verified patient-level split and its manifest hash.
- Train baseline and V2 on exactly the same images, masks, resolution, and patient split.
- Use at least three fixed seeds for each model.
- Select checkpoints and thresholds using validation data only.
- Evaluate the held-out test split once per final selected checkpoint/threshold.
- Report per-image Dice, precision, recall, IoU, sensitivity at lesion level if lesion objects can be defined, false-positive area, and empty-mask behavior.
- Include median, interquartile range, and per-case distributions; do not report only a pooled pixel score.
- Record GPU/CPU model, software versions, runtime, peak memory, seed, config, data manifest hash, and checkpoint hash.

## Ablations (one change at a time)
1. Baseline U-Net as previously implemented.
2. V2 GroupNorm with no augmentation.
3. V2 GroupNorm with intensity augmentation.
4. Only after stable results: compare a pretrained encoder or a vessel-aware multi-task design.

## Interpretation
- GroupNorm and intensity augmentation are hypotheses, not guaranteed improvements.
- A higher validation Dice alone is not proof of better stenosis measurement.
- Pixel overlap does not validate lesion localization, percentage stenosis, SYNTAX scoring, or treatment recommendations.
- If patient IDs cannot be recovered, the existing split must not be described as patient-independent. Reconstruct the cohort/split from traceable source records or acquire a properly documented dataset.

## Safety and scope
Research-only. No autonomous clinical decisions, treatment advice, or clinical deployment. A qualified clinical reference standard and independent validation are required before any clinical claim.
