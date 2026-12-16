# Coronary AI: Online Teacher / Offline Student Learning Contract

Status: research architecture proposal; not a claim of deployed inference or clinical validation.

## Product goal

Coronary AI has two cooperating inference paths:

1. **Offline student (Android):** runs locally, supports disconnected use, and never requires a cloud round trip for its baseline output.
2. **Online teacher (remote inference service):** may run a heavier approved computer-vision model and return a structured second analysis when the user explicitly consents and connectivity is available.

The teacher is not assumed to be a general-purpose LLM. Quantitative angiography tasks must be performed by task-specific, validated computer-vision models and calibrated measurement code. An LLM may help explain a report, but must not invent vessel geometry, stenosis, lesion length, SYNTAX components, stent dimensions, or complication findings.

## Non-negotiable safety and privacy rules

- No image, cine, DICOM, video, metadata, or patient identifier is uploaded without an explicit per-case consent action.
- Default behavior is local-only. Network failure falls back to local analysis; it must not block offline use.
- Strip patient identifiers and unnecessary DICOM metadata before any permitted upload. Do not send raw patient data to third-party model APIs.
- The teacher response is a research/decision-support candidate, not a diagnosis or treatment order.
- Low image quality, missing calibration, uncertain vessel identity, out-of-distribution input, or model disagreement must produce an explicit abstention / specialist-review state.
- A teacher output is never training truth merely because the model produced it.
- Only a qualified reviewer-confirmed annotation/result can enter the approved training queue. Preserve reviewer identity in the secured audit system, not in public datasets or Git.
- Never automatically update a deployed phone model from a single case or directly from a teacher response.
- No patient images, masks, datasets, credentials, API keys, or local asset manifests belong in this repository.

## End-to-end data flow

    Case opened
      |
      v
    Offline student inference ----------------------> Local result
      |                                                    |
      | user explicitly opts in                            | compare
      v                                                    v
    De-identification + consent gate <-------------- Online teacher result
      |
      v
    Authenticated HTTPS request (bounded size/time)
      |
      v
    Teacher model service
      |
      v
    Structured response + model/version/provenance
      |
      v
    Clinician review: accept / edit / reject / uncertain
      |
      v
    De-identified, reviewer-approved annotation queue
      |
      v
    Dataset version + patient-separated split + leakage checks
      |
      v
    Train candidate student model (offline, reproducible)
      |
      v
    Independent validation + calibration + subgroup / OOD checks
      |
      +---- fail ----> retain current model; record failure
      |
      +---- pass ----> signed model package + release approval
                             |
                             v
                      Android model update

## Teacher API contract (version 1)

### Request

- HTTPS only; bearer token held in platform secure storage / server secret manager, never committed to source.
- Include a random case request ID, API schema version, declared media type, image dimensions, and consent record reference.
- Upload one de-identified still image initially. Cine/video and DICOM are separate future capabilities with their own consent, metadata, size, and provenance contracts.
- Enforce a strict byte limit, decode limit, timeout, and accepted MIME types.
- Do not include patient name, date of birth, MRN, accession number, or raw DICOM headers.

### Response

Return a versioned JSON envelope with:
- request ID and schema version;
- model identifier, model version, weights digest, preprocessing version;
- input quality status and whether calibration is available;
- per-finding status: candidate, not_detected, uncertain, or not_assessed;
- vessel/segment and lesion candidate identifiers only when supported by the model;
- calibrated measurements with units and uncertainty intervals only when calibration and validation permit them;
- explicit abstention reasons and required human-review flags;
- no treatment instruction presented as an autonomous decision.

Missing or invalid fields must fail closed. Clients must reject unknown major schema versions and never interpret absent measurements as zero.

## Reviewer approval and learning records

Keep the following states distinct:
- teacher_proposed: model output only; not eligible for training.
- review_pending: awaiting qualified review.
- review_accepted: reviewer accepted with evidence.
- review_corrected: reviewer edited the candidate and confirmed the correction.
- review_rejected: candidate is wrong; do not train on the teacher label.
- review_uncertain: insufficient evidence; exclude from supervised training.

Each eligible sample needs:
- de-identified source reference and cryptographic content hash;
- annotation schema/version and source-image provenance;
- reviewer adjudication state and evidence;
- patient-level grouping key held in a protected data system so train/validation/test splits are patient-separated;
- explicit permitted-use/consent scope and retention policy.

The learning queue must not be a public GitHub artifact. It belongs in a controlled storage system with access controls, audit logs, encryption, and deletion/retention handling.

## Student training and promotion gates

A candidate model can be promoted only after all of the following:
1. Reproducible training configuration, dataset version, code commit, and weights digest are recorded.
2. Patient-level split integrity and duplicate/leakage checks pass.
3. Evaluation is performed on a locked test set not used for tuning.
4. Task-specific metrics are reported (e.g. lesion sensitivity, false positives per image, Dice/IoU for segmentation, measurement error and calibration error); accuracy alone is insufficient.
5. Confidence calibration, out-of-distribution behavior, image-quality failure modes, and clinically relevant subgroups are assessed.
6. A qualified clinical reviewer signs off on the intended research use.
7. Candidate is compared against the currently released student; regression thresholds are explicit.
8. The package is versioned, signed, rollback-capable, and distributed only after release approval.

No model is described as clinically validated until appropriate prospective/retrospective clinical validation and regulatory review have actually been completed.

## Hosting strategy

Keep the teacher service provider-agnostic behind the existing Android HTTPS transport. A free notebook runtime such as Colab is useful for experiments and training, but it is not a dependable always-on production API: sessions can expire, endpoints can disappear, and credentials must not be embedded in the app. A free hosted Space may also have cold starts, resource limits, or sleep behavior. Therefore:

- First prove the API locally or in a temporary research runtime using synthetic/de-identified test images.
- Keep provider-specific startup and model loading behind a small adapter.
- Treat any free host as a development/demo endpoint until uptime, privacy, access control, and operational limits are verified.
- Do not call a scaffold a connected AI model until real approved weights are loaded and a real request has passed an end-to-end smoke test.

## Current implementation boundary

This document defines the intended system contract. It does not claim that:
- a real online model or API is deployed;
- the old stenosis_model.pth checkpoint has been reconciled with its training architecture;
- the complication models (dissection, perforation, myocardial bridge) have been trained;
- online/offline learning is running;
- clinical performance has been established.

The next engineering increments are: (1) inspect and test the existing teacher endpoint/Android transport branches together, (2) choose a temporary research host without storing secrets in the app, (3) load an approved model adapter and weights, (4) pass a synthetic-image end-to-end test, and only then (5) enable consent-gated case review. The student training pipeline remains approval-gated and separate from inference.
