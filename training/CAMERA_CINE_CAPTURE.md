# Phone-camera Cine provenance and bounded sampling

The Android app already supports CameraX live preview, still capture, silent video recording, encrypted temporary storage, local file import, and DICOM frame extraction. This change labels phone-recorded monitor footage distinctly from imported video in every extracted frame's provenance.

- Imported video uses source kind `VIDEO_INPUT`.
- Phone-camera recording of the angiography monitor uses `CAMERA_MONITOR`.
- The phone-camera path samples at a requested 100 ms interval and allows at most 24 sampled frames per clip. The existing duration-aware sampler may widen the interval for longer clips to keep memory and processing bounded.
- The downstream sequence coordinator still limits segmentation inference to its configured frame budget (currently 12 by default); extra sampled frames contribute to frame-quality and temporal-summary checks, not a temporal neural-network diagnosis.
- C-arm angles, projection identity, and physical calibration are not inferred from a phone video. They remain unknown unless separately supplied from a trusted source.

This is provenance and research-pipeline hardening only. It does not detect coronary disease or complications, infer cardiac phase, validate temporal model performance, or establish clinical utility. Phone-recorded monitor footage may contain moiré, glare, display refresh artifacts, perspective distortion, and loss of DICOM metadata. Prefer the original DICOM Cine/PACS export whenever available.
