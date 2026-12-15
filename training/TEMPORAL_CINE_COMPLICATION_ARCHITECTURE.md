# Temporal Cine Complication Analysis — Research Architecture

**Status:** design contract only; not a trained model, diagnostic device, or clinically validated workflow.  
**Parent:** PR #39 multi-label single-frame training scaffold.  
**Purpose:** define the minimum safe sequence-level extension for research review of dissection, perforation, and myocardial bridge.

## 1. Why a separate sequence model is required

The current complication trainer treats each image as an independent sample. Repeating adjacent Cine frames as separate rows does not teach temporal behavior. The existing frame-change analyzer is a coarse luminance/scene-change proxy; it cannot identify contrast flow, cardiac phase, vessel-wall injury, or myocardial bridging.

The sequence model must receive an ordered set of frames and their provenance as one case-level sample. It must not infer physiology from frame order alone.

## 2. Input contract

Each sequence contains:

- patient_id, case_id, and source_id (de-identified identifiers);
- a single acquisition/source identity for all frames in that sequence;
- decoded frames with unique frame_index and source-relative timestamp_ms;
- view_identifier and, when available, primary/secondary projection angles;
- explicit cardiac_phase values (SYSTOLE, DIASTOLE, UNKNOWN) with a provenance field identifying whether phase was recorded by the acquisition system or adjudicated by a qualified annotator;
- per-frame image-quality and visibility annotations;
- sequence-level labels for each complication using the existing controlled vocabulary: PRESENT, ABSENT, INDETERMINATE, NOT_ASSESSABLE.

Reject or abstain when timestamps are missing/duplicated/non-monotonic, frames mix source identities, provenance is incomplete, or a required phase annotation is absent. Never manufacture timestamps or cardiac phase from list position.

### Multi-view rule

Different C-arm projections are distinct view groups, not consecutive frames of one temporal sequence. Analyze each view as its own temporal sequence. Cross-view association is a later, separately validated stage and must use projection metadata; do not concatenate unrelated views and treat the result as Cine motion.

## 3. Model architecture (initial, deliberately modest)

1. **Frame encoder:** shared 2D image encoder applied independently to each accepted frame.
2. **Temporal representation:** masked temporal convolution / gated temporal pooling over timestamp-ordered frame embeddings. Padding and excluded frames must be masked; timestamps or elapsed-time features must be explicit inputs.
3. **Task heads:** three independent logits in the exact adapter order:
   - channel 0: DISSECTION
   - channel 1: PERFORATION
   - channel 2: MYOCARDIAL_BRIDGE
4. **Quality/abstention gate:** sequence-level eligibility check before model inference; low-quality or insufficient-evidence sequences return NOT_READY / INSUFFICIENT_EVIDENCE, not a negative result.

Do not start with a large transformer unless dataset size and patient-level validation justify it. A compact temporal CNN is a baseline to compare against frame-only pooling. All model outputs remain research-only specialist-review flags.

## 4. Task-specific evidence requirements

### Dissection
May be reviewed from a suitable still image or Cine sequence. A sequence model may use temporal context, but a classifier score does not localize a flap or establish dissection. Localization requires a separately trained and validated localization/segmentation model with frame-level annotations.

### Perforation / extravasation
Requires Cine evidence and explicit annotation of suspected extravascular contrast accumulation/leakage across time. A single still image is insufficient for this temporal task. The current brightness-difference proxy is not a leakage detector and must not be used as a substitute.

### Myocardial bridge
Requires explicit, verified systolic and diastolic phase labels and expert annotation of systolic compression with diastolic release. Frame order, heart rate, or brightness variation alone cannot establish phase or the finding.

## 5. Annotation and dataset rules

- Keep patient-level train/validation/test isolation; never split frames from one patient across partitions.
- The independent annotation and adjudication rules in the existing complication protocol remain mandatory.
- Store sequence membership explicitly; all frames in a sequence share the same case/source identity.
- Preserve indeterminate and not-assessable labels as masked targets, never convert them to negatives.
- Require both positive and negative adjudicated sequence examples for each label in train, validation, and locked test sets before reporting discrimination metrics.
- For temporal endpoints, annotations must refer to the full sequence and include the evidence interval/frame references where applicable.
- De-identify both metadata and pixel data; manifest validation alone cannot prove pixel-level de-identification.

## 6. Training and evaluation

- Train on sequence-level samples with masked multi-label binary cross-entropy.
- Compare against a frame-only baseline and a simple temporal-pooling baseline.
- Tune thresholds only on a patient-independent calibration cohort; bind thresholds to model version, calibration ID, and validation cohort ID.
- Evaluate the locked patient-level test set once after model selection.
- Report per-label sensitivity, specificity, PPV, NPV, AUROC, AUPRC, calibration, confidence intervals, and abstention/coverage. Include subgroup and acquisition/view analysis where sample size permits.
- Do not publish a performance claim when the test cohort is too small or lacks positive/negative cases.

## 7. Runtime output and safety behavior

The sequence model may eventually export a TFLite model with three independent logits matching the existing output adapter order. Until weights, calibration, and external validation exist, the manifest must state:

- researchOnly: true
- calibrationStatus: NOT_CALIBRATED
- no clinical thresholds
- no diagnosis, localization, treatment recommendation, stent sizing, PCI/CABG strategy, or SYNTAX score derived from this complication classifier.

A score below a threshold must never be displayed as absent. Missing temporal evidence must produce an explicit abstention state.

## 8. Acceptance criteria for implementation

1. Typed sequence/frame metadata contract with source identity, frame index, timestamp, view, and explicit phase provenance.
2. Deterministic validation and unit tests for mixed sources, duplicate frames/timestamps, non-monotonic time, missing phase evidence, and separate view groups.
3. Sequence-level annotation manifest and patient-level split validator.
4. Synthetic tensor-shape tests for variable-length sequences and masking.
5. Trainer tests proving masked labels do not contribute to loss and output order is stable.
6. TFLite export smoke test confirming [1, 3] independent-logit output.
7. Documentation clearly distinguishing research software from clinical validation.

**No clinical use:** this document specifies a research engineering path only. Clinical use requires representative data, independent external validation, regulatory review, and prospective evaluation under appropriate oversight.
