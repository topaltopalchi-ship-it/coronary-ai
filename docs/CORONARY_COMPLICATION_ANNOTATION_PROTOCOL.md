# Coronary Complication Dataset Annotation Protocol (Research Draft)

## Status and scope

This document defines a conservative annotation and dataset-governance protocol for research models that may flag:
- coronary dissection,
- coronary perforation / extravasation,
- myocardial bridging with dynamic systolic compression.

It is a data specification, not a diagnostic guideline, model, or clinical workflow. It does not define treatment, device selection, or thresholds for clinical action. All model outputs remain research-only and require qualified specialist review.

## Unit of annotation

Use a **patient-level case** as the split and governance unit. Within each case, preserve:
1. study and acquisition identifiers (pseudonymous),
2. source type (DICOM XA, exported Cine, still image),
3. projection/view metadata (primary and secondary angles when available),
4. frame index and acquisition timestamp / frame time,
5. cardiac phase only when explicitly annotated or reliably supplied by the source,
6. image-quality and visibility limitations,
7. lesion/segment localization with a documented coronary segment ontology version.

Do not infer missing angles, timestamps, cardiac phase, or vessel segment from filenames or model predictions. Store unknown values as unknown.

## Label ontology

Each case and each annotated finding must have one of these adjudicated states:
- `PRESENT`: visible evidence meets the study annotation definition.
- `ABSENT`: the relevant anatomy and temporal evidence are adequately visualized and no finding is identified.
- `INDETERMINATE`: image quality, projection, timing, or evidence is insufficient or conflicting.
- `NOT_ASSESSABLE`: required sequence or view is not available.

Never collapse `INDETERMINATE` or `NOT_ASSESSABLE` into `ABSENT`.

### Dissection

Annotate the visible suspected site and evidence frames. Record the observed feature(s), such as a visible flap-like linear structure, double-lumen appearance, or contrast staining pattern, using the local expert-approved annotation vocabulary. Record competing explanations and uncertainty. A single still may be retained as a **review-only image label**, but must not be used as temporal confirmation.

### Perforation / extravasation

Require a Cine sequence when available and annotate the frames showing suspected extravascular contrast, its location, and its temporal evolution. Record whether the finding could instead represent vessel overlap, side-branch filling, motion, streaming, or persistent staining. Do not label perforation solely from a brightness change or a model-generated risk score.

### Myocardial bridging

Require a sequence that permits comparison across cardiac phases. Annotate the segment and the frames supporting systolic compression and diastolic release/re-expansion. If phase cannot be established, mark the case `INDETERMINATE` or `NOT_ASSESSABLE`; do not infer phase from frame order alone.

## Annotation record (logical schema)

Each finding record should contain:
- `case_id` (pseudonymous patient-level identifier),
- `study_id` and `source_id` (pseudonymous),
- `finding_type` (DISSECTION | PERFORATION | MYOCARDIAL_BRIDGE),
- `case_label` (PRESENT | ABSENT | INDETERMINATE | NOT_ASSESSABLE),
- `vessel_segment_id` and ontology version, or explicit UNKNOWN,
- `view_identifier`, primary angle, secondary angle, each nullable,
- frame evidence list: frame index, timestamp/frame time, cardiac phase, and annotation role,
- visible evidence descriptors and alternative explanations,
- image-quality limitations,
- annotator pseudonymous IDs, expertise role, annotation timestamps,
- adjudication status, adjudicator IDs, disagreement notes,
- dataset version and annotation protocol version.

A missing value must remain null/unknown; do not fill it with a guessed value.

## Review and adjudication

1. Two qualified readers independently annotate each candidate case using the same protocol version.
2. Readers are blinded to model predictions and to each other's labels during initial annotation.
3. Disagreements are resolved by a third qualified adjudicator or a documented consensus session.
4. Preserve original reader labels and adjudication history; never overwrite disagreement history.
5. If consensus cannot be reached, retain `INDETERMINATE`.
6. Periodically re-annotate a blinded sample to measure intra-reader and inter-reader agreement.

The project must define reader qualifications and local review governance before collecting production labels.

## Dataset partitioning and leakage prevention

- Split strictly by patient/case, never by frame or image.
- All frames, views, exports, and repeat acquisitions from one patient must remain in one partition.
- Keep a locked patient-level external test cohort from a different time period and, where possible, different sites or equipment.
- Fit preprocessing statistics, calibration, and thresholds only on training/validation data.
- Do not use test-set feedback to tune the model.
- Report cohort composition, exclusions, missingness, class balance, and acquisition-device distribution per split.

## Data quality, privacy, and provenance

- Remove direct identifiers and inspect DICOM headers, burned-in annotations, overlays, and exported filenames for personal information before research use.
- Maintain lawful access, institutional approvals, consent/waiver records, and data-retention controls outside this repository.
- Preserve source checksums and immutable provenance metadata for each derived frame.
- Never alter diagnostic pixels without recording the transformation and retaining a traceable source.
- Do not commit patient images, DICOM files, identifiable metadata, access tokens, or private clinical records to Git.

## Model evaluation requirements

Evaluate each finding separately; do not report one pooled accuracy as proof of performance. At minimum report:
- patient-level sensitivity and specificity with confidence intervals,
- precision / positive predictive value at the evaluated prevalence,
- AUROC and AUPRC where appropriate,
- calibration and uncertainty / abstention coverage,
- false positives by relevant confounder and image-quality subgroup,
- performance by site, device, projection, and input mode (still vs Cine),
- reader agreement and adjudication rate.

Use patient-level bootstrap confidence intervals. Keep all frames from a patient together during resampling. A model must be allowed to abstain when evidence is insufficient. Report the proportion of cases sent to abstention/review.

## Release gate

No finding detector may be described as clinically validated or used to guide care until there is:
1. a frozen, versioned annotation protocol,
2. expert-adjudicated patient-level datasets,
3. leakage-controlled internal and external validation,
4. prospective workflow evaluation and appropriate regulatory / institutional review,
5. documented failure analysis and monitoring plan.

Until then, outputs are research candidates for specialist review only.
