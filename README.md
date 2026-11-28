# CORONARY AI
Offline-first Android foundation for coronary angiography workflow assistance.

## Foundation
- Kotlin + Jetpack Compose.
- Local-first architecture; no INTERNET permission or cloud runtime dependency.
- French catheter calibration model (5F/6F/7F; 6F default).
- Room/SQLite case storage schema.
- CameraX dependencies prepared for later capture integration.
- GitHub Actions builds a development APK and runs unit tests.

## Calibration limitations
French size is a nominal outside-diameter convention (1F = 1/3 mm). Actual device dimensions and manufacturer tolerances must be checked against the specific catheter instructions for use. A catheter-derived scale is only a local estimate; it does not correct perspective, detector geometry, magnification, motion, or depth-plane differences between catheter and vessel. Do not label measurements clinically accurate without validated acquisition geometry and clinical validation.

## Planned
Image ingest and quality control; frame extraction and geometric correction; coronary anatomy and complication analysis; patient-context PCI decision support; procedure event capture and structured report; PDF/printing; cath-lab workstation with validated DICOM/video ingest; optional future ECG and hemodynamic adapters.

## Safety
Engineering prototype only; not a validated medical device. It does not diagnose disease or recommend treatment for actual patients. All outputs require interventional-cardiologist review. Clinical use requires representative independently annotated datasets, prospective validation, risk management, cybersecurity/privacy review, and applicable regulatory clearance.
