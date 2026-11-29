# Hospital workflow observations — 2026-11-29

This note records a limited, informal observation shared by the project owner after visiting a hospital and viewing its angiography/DICOM software. The software name, vendor, version, and angiography system model have not yet been identified.

## Confirmed observations

- The hospital software has a vessel-diameter measurement feature.
- The operator must open the measurement option manually and complete a relatively long, multi-step workflow before a result is displayed.
- Data transfer between systems is performed through a cable.
- The cable type, connection protocol, data format, and export/import workflow have not yet been confirmed.

These are observations from one visit, not a benchmark or a claim about all hospital systems.

## CORONARY AI design implications

1. Keep a fast, explicit two-point measurement path available from the active image.
2. Make the measurement target clear before placing points: catheter calibration, vessel diameter, reference diameter, or minimum lumen diameter.
3. Show the pixel distance immediately and allow one deliberate action to transfer it to the matching field.
4. Preserve the source frame identity for all measurements; invalidate prior measurements when the active frame changes.
5. Do not convert pixels to millimeters unless the calibration and image-quality/geometry safeguards pass.
6. Keep manual measurements visibly identified as operator-selected estimates. Do not present them as automatic vessel segmentation or a clinically validated measurement.
7. Design future DICOM/workstation import around standard, authorized file/network interfaces. Do not assume that the observed cable is USB, Ethernet, or a supported direct phone connection.

## Questions for the next authorized observation

- Exact software product name and version.
- Angiography system manufacturer and model.
- Whether the measurement is point-to-point, edge tracing, or a calibrated vessel analysis workflow.
- Whether the result is shown in pixels, millimeters, or both.
- Whether calibration is performed manually or obtained from acquisition metadata.
- Cable type and the two systems it connects.
- Available authorized export formats (for example, DICOM or video); do not infer formats from the cable.
- Whether an anonymized educational sample can be provided under hospital authorization.

## Safety and privacy

Do not photograph or transfer patient-identifiable data. Do not connect an external phone or storage device to hospital equipment without explicit authorization from the responsible technical staff. Any future integration must be tested with synthetic or authorized anonymized data and validated independently before clinical use.
