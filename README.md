# CORONARY AI

Offline-first Android engineering prototype for coronary angiography media intake, technical image processing, and research-only workflow support.

## Hybrid architecture status

- The Android app remains offline-first and uses its local TensorFlow Lite runtime when a verified model package is installed.
- A separate Hugging Face ZeroGPU Gradio teacher-service scaffold now exists under `teacher_service/`; it is deliberately fail-closed and returns `MODEL_NOT_CONFIGURED` until a reviewed coronary-specific model adapter and verified weights are configured.
- The Android app is **not yet connected** to the online service. No images are uploaded and no cloud inference is currently performed by the Android app.
- The planned online workflow is opt-in per case, de-identification-gated, and requires explicit user confirmation. Online predictions are untrusted proposals and cannot become training labels until qualified-clinician approval.
- Only approved, de-identified, research-authorized samples may enter the encrypted training dataset and later offline-student training workflow.

See [the hybrid architecture plan](docs/HYBRID_ONLINE_OFFLINE_PLAN.md) and [the ZeroGPU teacher scaffold](teacher_service/README.md).

## Current implementation

- Kotlin, Jetpack Compose, CameraX, local TensorFlow Lite runtime, Room/SQLCipher foundation.
- Camera still frames, local still images, local videos, and supported DICOM cine frames converge on the shared offline sequence-analysis coordinator.
- Imported files remain at their selected local URI; original files are not modified or uploaded.
- Model packages are imported from local storage/USB, validated, installed in app-private storage, and loaded automatically into the research runtime.
- The UI automatically performs technical quality screening and sequence processing when a supported input and a verified local model are available. User actions are still required to grant camera access, choose a local media file, or choose a model package.

## Local media intake and automatic processing

### Camera and still images
- CameraX supports rear-camera preview, touch-to-focus, still-frame capture, and silent temporary video recording.
- Imported still images are decoded automatically, bounded to a maximum 2048-pixel long edge, copied into the shared frame path, and screened for preliminary blur, contrast, and glare indicators.
- Camera and still-image inputs are marked as not quantitatively calibrated. No pixel-to-millimetre conversion or stenosis percentage is enabled for these sources.
- Bitmap ownership is separated between preview and analysis copies; lifecycle cleanup is implemented but still requires device-level memory testing.

### Video
- Camera video is temporarily recorded as silent MP4 (200 MB limit), then encrypted locally as independently authenticated AES-GCM chunks. The plaintext temporary file is deleted after successful encryption.
- Imported local video and encrypted camera video are sampled automatically and passed to the shared sequence-analysis coordinator when the local model is ready.
- The current automatic sequence path is bounded to at most 12 sampled frames per run. It preserves source timestamps and provenance; this is a research pipeline, not validated coronary motion or contrast-flow analysis.
- Android video rotation/orientation behavior and codec compatibility still require device testing.

### DICOM
- On file selection, the app automatically inspects DICOM metadata and attempts to extract up to 12 evenly spaced cine frames.
- Current pixel decoding is deliberately limited to Part 10, Explicit VR Little Endian, native uncompressed, single-sample MONOCHROME Pixel Data. Unsupported transfer syntaxes, compressed/encapsulated data, and unsupported pixel layouts are rejected rather than guessed.
- The extracted frames are passed to the same sequence-analysis coordinator. If the model is not yet available, extracted frames are retained locally until the model is loaded, then analysis starts automatically.
- The current reader does not implement compressed transfer-syntax decompression, full Enhanced XA object semantics, Modality/VOI LUT Sequence decoding, or vendor-specific private-tag interpretation. Technical preview applies Rescale Slope/Intercept and the first Window Center/Width pair when present (LINEAR, LINEAR_EXACT, or SIGMOID); otherwise it uses stored-range mapping. Modality/VOI LUT Sequence files are rejected by the preview renderer rather than displayed with an incorrect transform. This is not diagnostic display.
- Pixel Spacing metadata is not, by itself, a validated QCA calibration. DICOM pixel extraction does not establish a clinical measurement scale. The research calibration contract requires frame identity, image dimensions, separate horizontal/vertical mm-per-pixel scales, evidence and reviewer references, explicit same-vessel-plane confirmation, and approved review status before returning a millimetre distance. Pending, rejected, missing-evidence, or plane-mismatched calibrations return no measurement. This is an engineering gate only; no calibration UI, automatic calibration detector, QCA, or clinical validation is implemented.

## Local model package and inference

- A strict ZIP package contract expects a manifest and one TFLite artifact. The installer rejects unexpected entries, path traversal, duplicate files, oversized content, invalid manifests, and hash mismatches.
- SHA-256 verifies artifact integrity against the supplied manifest; it does not authenticate the publisher or prove model quality.
- Verified packages are installed in app-private storage and automatically re-verified before runtime loading.
- The runtime validates declared tensor metadata and preserves raw output shape and frame provenance. A generic spatial decoder can produce class-index maps from compatible tensors shaped [1, H, W, C].
- No trained or clinically validated coronary model weights are bundled. The generic decoder does not know which class means LAD, LCX, RCA, lumen, lesion, or background unless a separately validated model-specific mapping is supplied.

## Sequence analysis and quality safeguards

- The shared coordinator performs bounded temporal sampling, preliminary frame-quality screening, local inference, and conservative multi-view association.
- Quality heuristics include luminance contrast, bright-pixel/glare fraction, Laplacian edge-energy blur estimates, and simple inter-frame changes. Thresholds are generic research heuristics, not angiography-calibrated acceptance criteria.
- Multi-view readiness checks do not constitute 3D reconstruction, geometric calibration, or proof that two acquisitions depict the same lesion.
- Inadequate or unsupported input should be rejected or marked uncertain; no automatic clinical interpretation is permitted.
- A technical research report draft can record processing status and quality-gate results. It does not contain vessel diagnosis, stenosis percentage, SYNTAX score, or treatment recommendations.

## SYNTAX Score I research engine

- The repository contains a rule-based SYNTAX I research calculator with dominance-specific segment weights, lesion modifiers, CTO handling, bifurcation/Medina and trifurcation input checks, diffuse small-vessel observations, and serial-lesion review records.
- Modifier contributions are recorded per rule and checked against lesion and overall totals for arithmetic consistency.
- Inputs are structured specialist-entered observations. The engine does not detect lesions or anatomy from image pixels.
- The implementation is not certified as an official calculator and has not been validated against a complete official reference-case suite or independent clinical adjudication. It must not be used to guide actual patient care.

## Measurement workflow decision

Manual on-image ruler placement, catheter calibration, manual vessel-diameter entry, and manual stenosis arithmetic are not part of the intended workflow. Automatic QCA, vessel segmentation, lesion quantification, and reliable pixel-to-millimetre calibration are not yet implemented. In particular, filming a monitor with a phone cannot be treated as original DICOM geometry.

## Security and privacy status

- Room database encryption is applied only through the designated SQLCipher-backed database factory. The current UI does not yet persist patient cases in that database.
- The database passphrase is wrapped using Android Keystore AES-GCM and stored outside normal backup paths. Key loss deliberately fails closed; encrypted export, recovery, and rotation workflows remain incomplete.
- Camera recordings use local authenticated encryption. Imported source files remain under the control of the selected storage provider and are not copied into an encrypted case archive.
- Encryption and local-only processing are engineering controls, not a complete security/privacy certification. Logs, screenshots, device compromise, access control, case lifecycle, backup, export, and recovery require further design and testing.

## Remaining engineering work

- Select, license-review, and validate a coronary-specific online teacher model; implement its adapter and immutable model version.
- Implement explicit de-identification, consent, and per-case online transfer; validate response provenance and coordinate mapping.
- Integrate the online review UI with the existing clinician approval store.
- Train, evaluate, and package an actual offline student model; no trained coronary model weights are currently bundled.
- Implement and validate LAD/LCX/RCA segmentation, lumen boundaries, lesion detection, and calibrated QCA.
- Complete robust DICOM support, including clinically relevant transfer syntaxes and enhanced XA/Cine structures.
- Validate temporal and multi-view association against independently annotated sequences.
- Complete structured specialist reporting, case lifecycle, encrypted still-image handling, export, and recovery.
- Conduct representative retrospective and prospective validation, risk management, cybersecurity/privacy review, and applicable regulatory assessment before any clinical use.

## Safety

CORONARY AI is an engineering and research prototype, not a validated medical device. It must not diagnose patients or recommend PCI, CABG, or devices for actual clinical care. No image-derived output or SYNTAX calculation is clinically enabled. Any future clinical feature requires independent specialist review, representative annotated data, rigorous validation, and applicable regulatory clearance.
