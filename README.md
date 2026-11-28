# CORONARY AI
Offline-first Android foundation for coronary angiography workflow assistance.

## Foundation
- Kotlin + Jetpack Compose.
- Local-first architecture; no INTERNET permission or cloud runtime dependency.
- French catheter calibration model (5F/6F/7F; 6F default).
- Room case storage configured to use SQLCipher encryption.
- Database passphrase generated randomly and wrapped with an Android Keystore AES-GCM key.
- Wrapped passphrase stored in `noBackupFilesDir`; missing keys fail closed.
- CameraX capture pipeline and GitHub Actions unit-test/debug-build workflow.

## Data protection status
The Room database is encrypted only when it is opened through `CoronaryDatabase.getInstance(context)`. Do not create another Room builder for these entities without the SQLCipher factory. The current app UI does not yet write patient data to the database. Database encryption is an engineering control, not a complete privacy/security certification; logs, exports, screenshots, temporary media, backups, device compromise, and user access still require separate controls and testing.

The passphrase is installation-specific. If Android Keystore material is invalidated or lost while the encrypted database remains, the application deliberately refuses to generate a replacement key because doing so would make existing records unrecoverable. A supported encrypted export/recovery workflow and key-rotation policy are still required before real patient data is stored.

## Calibration limitations
French size is a nominal outside-diameter convention (1F = 1/3 mm). Actual device dimensions and manufacturer tolerances must be checked against the specific catheter instructions for use. A catheter-derived scale is only a local estimate; it does not correct perspective, detector geometry, magnification, motion, or depth-plane differences between catheter and vessel. Do not label measurements clinically accurate without validated acquisition geometry and clinical validation.

## Planned
Automated image quality control; frame extraction and geometric correction; coronary anatomy and complication analysis; patient-context PCI decision support; procedure event capture and structured report; PDF/printing; cath-lab workstation with validated DICOM/video ingest; optional future ECG and hemodynamic adapters.

## Safety
Engineering prototype only; not a validated medical device. It does not diagnose disease or recommend treatment for actual patients. All outputs require interventional-cardiologist review. Clinical use requires representative independently annotated datasets, prospective validation, risk management, cybersecurity/privacy review, and applicable regulatory clearance.
