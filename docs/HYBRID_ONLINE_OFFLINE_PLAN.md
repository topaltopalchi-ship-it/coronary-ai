# Coronary AI — ZeroGPU Teacher + Android Offline Student

## Selected product configuration

- Online teacher: Hugging Face Spaces ZeroGPU (free quota; best-effort research/demo service).
- Offline student: TensorFlow Lite runtime on Android; inference must work with network disabled.
- Learning policy: only samples explicitly reviewed and approved by a qualified clinician may enter the training export.
- No automatic upload. Online analysis is opt-in per case and requires de-identification and research-use authorization.

## Important deployment limitation

ZeroGPU is not a permanent, guaranteed, zero-cost production API. Current Hugging Face documentation describes a free-account daily GPU quota of 5 minutes, shared GPU allocation/queueing, Gradio-only compatibility, and eligibility requirements for hosting free ZeroGPU Spaces. The app must handle quota exhaustion, queue delays, sleeping/unavailable Space, timeouts, and model-not-configured responses. Do not promise uninterrupted service or customer-scale capacity.

Official references:
- https://huggingface.co/docs/hub/spaces-zerogpu
- https://huggingface.co/docs/hub/en/spaces-api-endpoints

## Existing repository foundation

The branch `feature/teacher-student-learning-pipeline` already contains:
- Android local TFLite model-package contract/runtime.
- local image/video/DICOM intake and technical quality gates.
- teacher prediction/review contracts.
- encrypted approved-sample storage and explicit training export.
- training scripts and patient-group split support.
- research-only SYNTAX rule calculator based on structured specialist input.

These are engineering foundations, not proof of trained coronary model accuracy. The currently bundled Android code does not contain validated coronary model weights. The current teacher/student contracts do not call an online endpoint.

## Target architecture

1. Android imports a supported image or DICOM-derived frame.
2. Local quality and format checks run first.
3. User explicitly chooses online analysis for that case.
4. Before network transfer, app verifies de-identification and research-use authorization; it shows what will be sent and obtains confirmation.
5. A temporary, scoped upload sends only the de-identified frame and a request identifier to the ZeroGPU Space. No patient name, MRN, DOB, accession number, institution metadata, or raw DICOM header is sent.
6. The online teacher returns a versioned proposal with source-frame SHA-256, dimensions, task, model ID/version, normalized regions, confidence and limitations.
7. Android validates the response against the exact source frame and rejects mismatched dimensions/hash/schema.
8. A qualified clinician accepts, edits, or rejects each proposal. Pending/rejected/unreviewed outputs are never training labels.
9. Only accepted/edited, de-identified, research-authorized samples are stored in the encrypted approval store.
10. An explicit export/training workflow creates patient-separated train/validation/test data. Model evaluation uses a locked patient-separated test set.
11. A model package is versioned, checksum-verified, reviewed, and manually installed on Android. Rollback to the prior package remains possible.

## Canonical prediction envelope

```json
{
  "schema_version": "1.0",
  "request_id": "uuid",
  "task": "VESSEL_SEGMENTATION",
  "model": {"id": "provider/model", "version": "immutable-revision"},
  "source": {"sha256": "64-hex", "width": 1024, "height": 1024},
  "status": "PROPOSAL",
  "confidence": 0.0,
  "regions": [
    {
      "label": "VESSEL_LUMEN",
      "geometry": "POLYGON",
      "points": [{"x": 0.1, "y": 0.2}, {"x": 0.2, "y": 0.2}, {"x": 0.2, "y": 0.3}]
    }
  ],
  "limitations": ["RESEARCH_ONLY", "NOT_FOR_CLINICAL_DECISIONS"]
}
```

Coordinates are normalized to the exact uploaded image. They are not millimetres and cannot independently produce QCA or stenosis percentage. A segmentation proposal is not a diagnosis.

## Model selection gate

No model is yet approved as the production teacher. Candidates must be checked for:
- coronary X-ray angiography domain match (not generic radiology or MRA);
- weights, inference code, and license compatibility;
- reproducible preprocessing and output label definitions;
- patient-separated and external validation results;
- image/frame provenance and supported formats;
- inference latency and memory within ZeroGPU limits.

Do not wire a placeholder or generic vision-language model as a coronary diagnostic engine. The Space in `teacher_service/` is intentionally fail-closed until a task-specific adapter and verified weights are configured.

## Scope boundaries

- SYNTAX score: existing calculator is a research calculator that needs complete reference-case validation; its inputs are specialist-entered observations, not image-derived findings.
- QCA / percent stenosis / stent sizing / dissection / PCI-vs-CABG: not enabled by this integration. These require separate validated algorithms, calibration and specialist adjudication.
- The product remains research-only and must not guide actual patient care until clinical, privacy, cybersecurity and regulatory validation is complete.
