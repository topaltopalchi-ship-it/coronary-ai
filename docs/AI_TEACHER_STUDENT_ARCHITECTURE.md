# CORONARY AI — Online Teacher / Offline Student Architecture

## Status and scope

This document defines the first safe integration boundary for a hybrid research pipeline. It does **not** claim that an online coronary model, a trained offline coronary model, or a clinical QCA system is already integrated.

The Android app remains offline-first. The online teacher is an optional, separately deployed research service. No image is transmitted by the Android app in this phase.

## Roles

### 1. Online teacher (research service)

The teacher must be a task-specific coronary angiography model/service with documented training data, intended use, input format, output schema, validation results, version, and licensing terms. It may propose:
- coronary vessel segmentation masks;
- vessel-tree / branch labels (LAD, LCX, RCA);
- candidate lesion regions;
- frame/keyframe quality or selection labels.

A general-purpose vision-language model is not accepted as the coronary image interpreter or QCA measurement engine. OpenAI's current image/vision guidance explicitly warns that its vision models are not suitable for specialized medical-image interpretation. It may later assist with non-diagnostic text formatting or developer tooling, subject to privacy review.

### 2. Review and curation gate

Teacher output is an **untrusted proposal**, never ground truth. A qualified reviewer must accept or correct it. The review record must retain:
- teacher model ID and version;
- source-frame SHA-256 and dimensions;
- task type and normalized coordinates;
- reviewer identity/role and review time;
- explicit de-identification and research-use authorization state;
- accepted, edited, rejected, or pending status.

No rejected, pending, unidentified, or unauthorized sample may enter the training set.

### 3. Offline student

The student is a locally packaged, versioned model executed by the existing local inference runtime. The student is trained outside the Android runtime on an approved research workstation, evaluated on patient-separated validation/test sets, packaged with a manifest and checksums, then imported locally. Android inference remains possible without internet.

## Data flow

1. A local camera, USB, or DICOM input enters the existing shared frame pipeline.
2. The local quality gate screens technical suitability. It does not diagnose anatomy.
3. In a future opt-in research workflow, only a de-identified, authorized frame may be exported to a secured teacher service. This transfer is not implemented in this commit.
4. The teacher returns a versioned prediction envelope with masks/regions and confidence metadata.
5. The proposal is validated against frame hash, dimensions, coordinate bounds, task schema, and model metadata.
6. A qualified reviewer accepts/corrects/rejects the proposal.
7. Only eligible reviewed samples are exported to an encrypted research dataset.
8. Training occurs on a controlled workstation. Split data by patient/study before training to prevent leakage.
9. Evaluate on a locked, independent test set, including acquisition sites, views, devices, and image-quality subgroups.
10. Package the student model with model card, preprocessing contract, labels, calibration limitations, checksum, and version. Install it through the existing local model package flow.

## Hard safety and privacy rules

- No automatic upload, background upload, or silent cloud inference.
- No patient identifiers, DICOM headers, overlays, burned-in text, or metadata are sent before a validated de-identification process and explicit authorization.
- No teacher prediction is automatically converted into a clinical report, diagnosis, treatment recommendation, or millimetre measurement.
- Pixel coordinates remain image coordinates. Millimetres require independently verified acquisition calibration; a phone recording of a monitor is not sufficient.
- A model update is never promoted merely because it was trained on more samples. It must pass predeclared regression, external validation, and specialist review.
- Keep the previous approved model available for rollback.
- The student must abstain when input quality, calibration, anatomy, or model confidence is inadequate.

## Technology choices

- **MONAI Label**: candidate annotation/active-learning framework for a custom coronary task app. Its stock radiology examples are not a ready coronary angiography model; custom task-specific models and workflows are required.
- **Teacher model**: select only after verifying a coronary angiography-specific model/service, model weights or endpoint availability, license, privacy terms, and independent validation. Published research demonstrates that a multi-stage workflow (vessel classification, keyframe selection, lesion detection, vessel segmentation, QCA) is technically plausible, but a paper is not a deployable model artifact.
- **OpenAI API**: not used for coronary image interpretation, vessel segmentation, lesion localization, or QCA. It may be considered later for non-clinical developer assistance or formatting already verified structured data, with no identifiable patient data.

## Implementation stages

### Stage A — repository contract (this change)
- Define a typed teacher prediction/review contract.
- Enforce metadata, frame identity, coordinate bounds, reviewer, de-identification, and research authorization before training eligibility.
- Add unit tests for the eligibility gate.
- No network permission, endpoint, API key, upload, training job, or model weights are added.

### Stage B — dataset and annotation tooling
- Add a local encrypted annotation dataset store and export/import format.
- Build a custom MONAI Label app or equivalent annotation UI for coronary angiography.
- Define label ontology and reviewer workflow.

### Stage C — teacher adapter
- Select a task-specific coronary model with evidence and lawful access.
- Implement a separate opt-in transport adapter on a controlled research workstation first.
- Add consent, de-identification, audit logs, rate limits, and deletion controls.
- Keep the Android app offline unless a later privacy/security review explicitly approves a transfer design.

### Stage D — student training and deployment
- Train segmentation/classification/localization tasks separately or in a documented multi-task architecture.
- Evaluate patient-separated and external datasets.
- Export a signed/checksummed model package compatible with the Android local runtime.
- Add rollback and model-version audit.

## Acceptance criteria

The hybrid pipeline is not considered implemented until:
- a real task-specific teacher model is selected and its license/privacy/validation are reviewed;
- an end-to-end de-identification and authorization gate is tested;
- predictions are reviewed and stored with provenance;
- only eligible samples reach training;
- an actual student model is trained and packaged;
- local inference is demonstrated with network disabled;
- independent technical and clinical validation is completed before any clinical use.
