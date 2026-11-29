# CORONARY AI
Offline-first Android foundation for coronary angiography workflow assistance.

## Foundation
- Kotlin + Jetpack Compose.
- Local-first architecture; no INTERNET permission or cloud runtime dependency.
- French catheter calibration model (5F/6F/7F; 6F default).
- Room case storage configured to use SQLCipher encryption.
- Database passphrase generated randomly and wrapped with an Android Keystore AES-GCM key.
- Wrapped passphrase stored in `noBackupFilesDir`; missing keys fail closed.
- CameraX live preview, tap-to-focus, still capture configured to prioritize image quality over latency, and silent temporary video recording.
- GitHub Actions unit-test, encrypted database instrumentation, and debug-build workflow.

## Data protection status
The Room database is encrypted only when it is opened through `CoronaryDatabase.getInstance(context)`. Do not create another Room builder for these entities without the SQLCipher factory. The current app UI does not yet write patient data to the database. Database encryption is an engineering control, not a complete privacy/security certification; logs, exports, screenshots, temporary media, backups, device compromise, and user access still require separate controls and testing.

The passphrase is installation-specific. If Android Keystore material is invalidated or lost while the encrypted database remains, the application deliberately refuses to generate a replacement key because doing so would make existing records unrecoverable. A supported encrypted export/recovery workflow and key-rotation policy are still required before real patient data is stored.

## Calibration limitations
French size is a nominal outside-diameter convention (1F = 1/3 mm). Actual device dimensions and manufacturer tolerances must be checked against the specific catheter instructions for use. A catheter-derived scale is only a local estimate; it does not correct perspective, detector geometry, magnification, motion, or depth-plane differences between catheter and vessel. Do not label measurements clinically accurate without validated acquisition geometry and clinical validation.

## Local media intake status
- The Android app now provides a Storage Access Framework picker for locally available images, videos, and DICOM files.
- The selected source is represented by its content URI and basic metadata; the original file is not modified or uploaded. A persisted read grant is retained while that source remains selected and released when replaced by another valid selection; a full case-deletion/recovery lifecycle is still pending.
- A bounded video-frame sampling engine now extracts one frame at a time from a local video URI (default 500 ms interval; the interval widens automatically for longer clips to cover the full duration, with a maximum of 120 frames and a 60 min maximum interval). The app now shows up to 24 small preview thumbnails, lets the user select a timestamp, and decodes the selected frame at full resolution for the existing manual calibration screen. Preview thumbnails are bounded and released with the panel; selected full-resolution bitmap ownership passes to the screen. The callback API still requires synchronous processing because its decoded bitmap is recycled after the callback. **Orientation limitation:** Android exposes video rotation metadata, but this prototype has not verified whether `MediaMetadataRetriever` returns already-rotated bitmaps consistently across devices and codecs. Do not use video-derived frames for quantitative diameter or stenosis measurements until rotation behavior is verified on the target device and the transform is explicitly validated.
- Internet downloads are intentionally outside the app's offline analysis path: users may obtain a file using the phone's browser/download manager, then import it locally while CORONARY AI remains offline.
- Camera capture and local-file selection are separate input paths; a shared frame-processing pipeline is still future work.
- The camera records silent MP4 clips with a 200 MB limit. After recording, the app encrypts the clip as independently authenticated AES-GCM chunks. Each file receives a fresh random 256-bit data key, wrapped by a dedicated Android Keystore AES-GCM wrapping key with a provider-generated IV; the wrapping-key alias was rotated for format version 2 so it does not reuse the earlier key policy. The authenticated file header binds the wrapped key and media metadata. A seekable `MediaDataSource` reads and authenticates chunks without writing a decrypted video copy. The current encrypted-media format is version 2; version 1 files are not migrated and temporary clips are cleaned at app launch. Interrupted plaintext recordings and incomplete `.partial` outputs are also cleaned at launch. This implementation is under CI/device testing and is not security-certified. User-imported media remains at its original selected URI and is neither copied nor modified; users must protect that external source themselves. Durable case lifecycle, encrypted still-image/cache handling, export/recovery, clinical image processing, and validated analysis remain incomplete.

## Manual image measurements
- The on-image two-point ruler supports four targets: catheter width for calibration, vessel diameter, reference diameter for the stenosis arithmetic, and minimum lumen diameter. The selected distance is transferred to the corresponding input field.
- Touch coordinates are mapped back to the source image's pixel coordinate system using the same fit-center geometry used to draw the image. Unit tests cover aspect-ratio fitting, out-of-image touches, source-coordinate mapping, round trips, and image boundaries.
- The ruler reports pixels only. It does not infer millimeters, identify vessel borders, or validate a measurement. The existing catheter calibration is still required for millimeter estimates, and the reference and minimum-lumen values must come from the same active frame.

## Current analysis safeguards
- A guarded arithmetic diameter-stenosis estimate is calculated from manually reviewed reference and minimum-lumen diameters only when both are estimated in the same frame. It applies no clinical severity thresholds and is not a diagnosis or PCI recommendation.
- Preliminary image-quality heuristics use luminance contrast, bright-pixel/glare fraction, and Laplacian edge-energy blur estimates. Selected-frame review uses a bounded 512-pixel preview copy; up to 24 video preview frames also receive preliminary flags. Thresholds are not clinically validated.
- A coarse temporal frame-change score is displayed during video review but cannot distinguish camera movement, vessel motion, contrast flow, heartbeat, or scene changes.
- Four-corner projective transform math with convexity validation and inverse mapping is implemented and unit-tested. The Android bitmap correction engine maps the selected quadrilateral into a bounded output bitmap (maximum 3072 px per side); the UI performs correction off the main thread and makes the corrected bitmap the active frame.

## Planned
- Automated coronary anatomy and vessel segmentation, lesion and complication analysis.
- Patient-context PCI decision support with validated clinical sources and independent clinical review.
- Procedure event capture, structured specialist report, PDF export and printing.
- Cath-lab workstation integration with validated DICOM/video ingest.
- Optional future ECG and hemodynamic adapters.

## Safety
Engineering prototype only; not a validated medical device. It does not diagnose disease or recommend treatment for actual patients. All outputs require interventional-cardiologist review. Clinical use requires representative independently annotated datasets, prospective validation, risk management, cybersecurity/privacy review, and applicable regulatory clearance.
