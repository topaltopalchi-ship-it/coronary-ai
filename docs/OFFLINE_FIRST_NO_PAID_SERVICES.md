# CORONARY AI — Offline-first plan (no paid services)

## Decision (2026-12-16)

The current development phase is **offline-only**. Do not deploy, subscribe to, or depend on Modal, Render, Hugging Face hosting, Supabase, paid APIs, or any other online inference/hosting service. No cloud endpoint or API key is required to build, install, or run the current Android research app.

The online engine is deferred until the project has a budget and the owner explicitly approves a provider. Preserve a clean future integration boundary, but do not add background upload, cloud inference, telemetry, remote model downloads, or network permissions as part of the current phase.

## Verified repository baseline

At the selected offline pipeline commit:

- Android manifest declares camera permission only; it does **not** declare INTERNET permission.
- TensorFlow Lite runtime dependency is present in the Android app.
- A local model runtime exists and accepts a verified local model artifact.
- Model packages can be imported from a local ZIP containing `manifest.json` and a `.tflite` artifact. The installer stores the package in app-private storage and verifies its SHA-256 digest.
- The package UI can rediscover and verify locally installed packages after app restart.
- The offline sequence coordinator performs quality screening and selects a bounded set of frames for local inference.
- Camera, local media, and DICOM/Cine processing primitives are present in this feature branch.

These are software infrastructure capabilities. They do **not** establish that a trained coronary model is available or that clinical tasks are implemented.

## Explicitly not yet available

- No trained, approved coronary segmentation weights are bundled with the repository.
- No verified LAD/LCX/RCA detector, lesion detector, dissection detector, perforation detector, myocardial-bridge detector, or QCA model is ready for clinical use.
- No validated automatic stenosis percentage, lesion length, reference diameter, stent sizing, PCI strategy, SYNTAX score, or CABG target recommendation is currently established by this runtime.
- The current sequence coordinator does not reconstruct a 3D coronary tree from multiple angiographic views.
- A successful SHA-256 check proves byte integrity only. It does not authenticate the publisher, prove model quality, or establish clinical validity.

The local model package UI must continue to label imported models as research-only. If no compatible model package is installed, the app must clearly report that the model is unavailable rather than generating synthetic or guessed measurements.

## Current offline architecture

1. **Input:** local still image, local video/Cine, or DICOM import.
2. **Frame preparation:** preserve source identity, dimensions, timestamp/frame index, view label, and available acquisition metadata.
3. **Quality gate:** flag unusable or uncertain frames; do not infer anatomy from image quality.
4. **Local inference boundary:** TensorFlow Lite runtime loads only a verified model package from app-private storage.
5. **Task-specific post-processing:** interpret outputs only when the model manifest explicitly declares output semantics and class roles.
6. **Measurement gate:** pixel measurements require source-matched calibration; millimetres must not be estimated without valid calibration.
7. **Review and reporting:** uncertain, uncalibrated, or unsupported results remain unavailable / specialist-review required.

## Deferred online phase

When funding is available and the owner approves it, an online inference adapter may be added behind a separate interface. The offline engine must remain fully functional without network access. The future online adapter must be opt-in, visibly disclose transmission, require explicit consent for each case/session, send only de-identified authorized data, and never silently upload patient data. No provider has been selected or connected.

## Work sequence from here

1. Stabilize and test the offline camera/image/video/DICOM ingestion path.
2. Verify local model package import, checksum rejection, restart rediscovery, and TFLite load behavior on a real Android device.
3. Recover and inspect the original training notebook/checkpoint; do not retrain from scratch until the checkpoint architecture and preprocessing are reconciled.
4. Rebuild the research segmentation model with a reproducible preprocessing and output contract.
5. Evaluate on patient-separated validation and locked test sets; document failure cases and abstention behavior.
6. Only after independent specialist validation, consider separate task-specific models for lesion and complication detection.
7. Add QCA, SYNTAX, PCI/CABG support only after required anatomy, calibration, and clinical evidence are available.

## Release gate

A successful Android build or local TFLite load is an engineering milestone, not a clinically validated coronary AI system. No diagnostic or treatment recommendation may be presented as reliable until the relevant model and full measurement pipeline have passed independent validation and regulatory review.
