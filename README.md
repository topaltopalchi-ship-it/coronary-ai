# CORONARY AI
Offline-first Android foundation for coronary angiography workflow assistance.

## Foundation
- Kotlin + Jetpack Compose.
- Local-first architecture; no INTERNET permission or cloud runtime dependency.
- Room case storage configured to use SQLCipher encryption.
- Database passphrase generated randomly and wrapped with an Android Keystore AES-GCM key.
- Wrapped passphrase stored in `noBackupFilesDir`; missing keys fail closed.
- CameraX live preview, tap-to-focus, still capture configured to prioritize image quality over latency, and silent temporary video recording.
- GitHub Actions unit-test, encrypted database instrumentation, and debug-build workflow.

## Data protection status
The Room database is encrypted only when it is opened through `CoronaryDatabase.getInstance(context)`. Do not create another Room builder for these entities without the SQLCipher factory. The current app UI does not yet write patient data to the database. Database encryption is an engineering control, not a complete privacy/security certification; logs, exports, screenshots, temporary media, backups, device compromise, and user access still require separate controls and testing.

The passphrase is installation-specific. If Android Keystore material is invalidated or lost while the encrypted database remains, the application deliberately refuses to generate a replacement key because doing so would make existing records unrecoverable. A supported encrypted export/recovery workflow and key-rotation policy are still required before real patient data is stored.

## Local media intake status
- The Android app now provides a Storage Access Framework picker for locally available images, videos, and DICOM files.
- The selected source is represented by its content URI and basic metadata; the original file is not modified or uploaded. A persisted read grant is retained while that source remains selected and released when replaced by another valid selection; a full case-deletion/recovery lifecycle is still pending.
- A bounded video-frame sampling engine now extracts one frame at a time from a local video URI (default 500 ms interval; the interval widens automatically for longer clips to cover the full duration, with a maximum of 120 frames and a 60 min maximum interval). The app now shows up to 24 small preview thumbnails, lets the user select a timestamp, and decodes the selected frame at full resolution for local frame review. Preview thumbnails are bounded and released with the panel; selected full-resolution bitmap ownership passes to the screen. The callback API still requires synchronous processing because its decoded bitmap is recycled after the callback. **Orientation limitation:** Android exposes video rotation metadata, but this prototype has not verified whether `MediaMetadataRetriever` returns already-rotated bitmaps consistently across devices and codecs. Video-derived frames are currently for visual review only; automated quantitative analysis is not yet available.
- Internet downloads are intentionally outside the app's offline analysis path: users may obtain a file using the phone's browser/download manager, then import it locally while CORONARY AI remains offline.
- Camera capture and local-file selection are separate input paths; a shared frame-processing pipeline is still future work.
- The camera records silent MP4 clips with a 200 MB limit. After recording, the app encrypts the clip as independently authenticated AES-GCM chunks. Each file receives a fresh random 256-bit data key, wrapped by a dedicated Android Keystore AES-GCM wrapping key with a provider-generated IV; the wrapping-key alias was rotated for format version 2 so it does not reuse the earlier key policy. The authenticated file header binds the wrapped key and media metadata. A seekable `MediaDataSource` reads and authenticates chunks without writing a decrypted video copy. The current encrypted-media format is version 2; version 1 files are not migrated and temporary clips are cleaned at app launch. Interrupted plaintext recordings and incomplete `.partial` outputs are also cleaned at launch. This implementation is under CI/device testing and is not security-certified. User-imported media remains at its original selected URI and is neither copied nor modified; users must protect that external source themselves. Durable case lifecycle, encrypted still-image/cache handling, export/recovery, clinical image processing, and validated analysis remain incomplete.

## Measurement workflow decision
Manual on-image ruler, catheter calibration, manual vessel-diameter entry, and manual stenosis arithmetic have been removed from the app. Philips angiography systems already provide these manual measurement functions. CORONARY AI is intended to focus on automated offline image analysis; automated vessel segmentation and quantitative lesion measurement are not yet implemented.

## Local model input pipeline
- A geometry-preserving frame preprocessor now converts full-resolution local angiography frames into the model's normalized FLOAT32 NHWC RGB input. It preserves aspect ratio with black letterboxing, retains frame provenance, rejects recycled frames and bounds the requested tensor size to a maximum of 1,048,576 pixels to prevent unbounded memory allocation. The original frame is never modified.
- Instrumentation tests cover aspect-ratio preservation, letterbox pixels, RGB normalization, provenance retention, source ownership, and input-size rejection. This is preprocessing infrastructure only; it does not identify vessels or lesions without trained model weights.

## Offline inference runtime contract
- A local TensorFlow Lite interpreter validates the model file's SHA-256 before and immediately before loading, then checks the declared FLOAT32 NHWC input shape and output tensor shape.
- The runtime accepts a declared multi-dimensional output tensor, including spatial layouts such as `[1, height, width, classes]`; it returns raw finite FLOAT32 values and preserves the output shape and frame provenance.
- Output values are not automatically converted into LAD/LCX/RCA labels, vessel masks, lesion borders, stenosis percentages, or clinical findings. A model-specific post-processor and validated model artifact are required before those features can be enabled.
- The runtime is local-only: it has no model download, network inference, or telemetry path. No trained coronary model artifact is currently bundled or approved for clinical interpretation.

## Current analysis safeguards
- Preliminary image-quality heuristics use luminance contrast, bright-pixel/glare fraction, and Laplacian edge-energy blur estimates. Selected-frame review uses a bounded 512-pixel preview copy; up to 24 video preview frames also receive preliminary flags. Thresholds are not clinically validated.
- A coarse temporal frame-change score is displayed during video review but cannot distinguish camera movement, vessel motion, contrast flow, heartbeat, or scene changes.
- Four-corner projective transform math with convexity validation and inverse mapping is implemented and unit-tested. The Android bitmap correction engine maps the selected quadrilateral into a bounded output bitmap (maximum 3072 px per side); the UI performs correction off the main thread and makes the corrected bitmap the active frame.

## Planned
- Actual DICOM Part 10 parsing and pixel decoding, including multi-frame cine and transfer-syntax validation.
- Automated coronary anatomy and vessel segmentation, lesion and complication analysis.
- Patient-context PCI decision support with validated clinical sources and independent clinical review.
- Procedure event capture, structured specialist report, PDF export and printing.
- Cath-lab workstation integration with validated DICOM/video ingest.
- Optional future ECG and hemodynamic adapters.

## Safety
Engineering prototype only; not a validated medical device. It does not diagnose disease or recommend treatment for actual patients. All outputs require interventional-cardiologist review. Clinical use requires representative independently annotated datasets, prospective validation, risk management, cybersecurity/privacy review, and applicable regulatory clearance.


## Offline inference integration increment
- Added a generic spatial segmentation decoder for verified local FLOAT32 outputs shaped `[1, height, width, classes]`.
- The decoder preserves frame provenance and converts each pixel's class scores to a class index using argmax. It intentionally does not assign anatomical labels such as LAD/LCX/RCA, calculate stenosis, or produce clinical interpretations.
- Added an offline pipeline that connects the existing SHA-256-verified local TensorFlow Lite runtime to the spatial decoder.
- Added synthetic unit tests for spatial decoding, raw logits, invalid tensor shapes, non-finite values, provenance preservation, and end-to-end pipeline wiring.
- No trained coronary model weights are included. A real model artifact, its exact input/output contract, representative annotated data, and independent clinical validation are still required before any clinical analysis can be considered.


## DICOM intake inspection increment
- Added a bounded DICOM Part 10 file-meta inspector. It checks the preamble/DICM marker and reads the Transfer Syntax UID from Explicit VR Little Endian file-meta information.
- The local review screen reads at most 1 MiB for this header inspection and displays whether the transfer syntax is recognized as native uncompressed, compressed/encapsulated, deflated, or unknown.
- This is metadata inspection only. It does not parse the full dataset, decode Pixel Data, handle multi-frame cine, decompress transfer syntaxes, apply modality LUT/rescale, or create diagnostic frames. No DICOM input is passed to the model runtime.
- Unit tests cover marker validation, explicit-VR transfer syntax detection, compressed syntax identification, truncated metadata and bounded input size.
