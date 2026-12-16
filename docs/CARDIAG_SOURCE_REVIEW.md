# CARDIAG source review — 2026-12-16

## Decision

**Promising for Coronary AI, but not cleared for ingestion or training.** The Zenodo dataset record describes relevant invasive coronary X-ray data and several annotation layers. However, the Zenodo Rights/License field is blank in the checked record. The GitHub repository's MIT LICENSE applies to the software repository; it does not establish a license for the separately hosted CARDIAG.zip dataset.

Do not download the archive into the project dataset, redistribute it, or use it for commercial or research training until the dataset rights holder confirms the permitted use in writing or publishes an explicit dataset license.

## Verified source facts

- Dataset record: https://zenodo.org/records/19958730
- DOI: 10.5281/zenodo.19958730
- Zenodo record creation/modified date shown: 2026-07-24.
- The record describes **644 data points** and the following contents per point:
  - original X-ray;
  - SYNTAX segment labels;
  - expert uncertainty masks;
  - catheter masks;
  - stenosis masks;
  - supplementary keyframes;
  - acquisition metadata including primary/secondary angles, SID, SOD, and horizontal/vertical imager pixel spacing;
  - hashed medical-center name and sample ID.
- Archive: CARDIAG.zip, approximately 4.6 GB. A separate models.zip is approximately 17.9 GB and is not needed for a first data audit.
- The repository README describes a five-center benchmark and reports leave-one-center-out experiments. Its reported macro-F1 values (best single model 0.456; ensemble 0.479) are benchmark results, not expected performance for our current U-Net.
- Code repository: https://github.com/cvlab-ai/cardiag-benchmark
- The repository's LICENSE is MIT and names the software copyright holders. It does **not** state that CARDIAG dataset contents are MIT-licensed.
- The Zenodo record's Rights/License field was blank when checked. A public download button is not a reuse license.

## Suitability for Coronary AI

Potentially high value, because the source describes pixel-level masks and metadata for multiple distinct tasks. It should not be treated as one generic binary mask dataset.

Proposed task mapping after rights and archive schema are confirmed:

| Annotation | Possible task | Important constraint |
|---|---|---|
| SYNTAX segment labels | Multi-class coronary segment segmentation | Preserve the source class ontology and uncertainty labels |
| Stenosis masks | Stenosis-region segmentation | Confirm whether masks are pixel-level and how lesion boundaries are defined |
| Catheter masks | Catheter segmentation / auxiliary task | Keep separate from vessel and stenosis targets |
| Expert uncertainty masks | Ignore/weight uncertain pixels | Do not convert uncertainty pixels into positive or negative labels |
| Supplementary keyframes | Temporal/context experiments | Keep frames grouped by patient/study/sequence |
| Acquisition geometry | Domain-shift analysis and calibration | Preserve units and original metadata |

The 644 data points must not be interpreted as 644 independent patients. The record lists hashed center IDs and sample IDs, but the public summary does not establish that sample ID equals patient ID or prove patient-level separation. Inspect the archive's data dictionary and ask the authors to define the hierarchy before assigning splits.

## Questions to resolve with authors / rights holder

1. What exact license or data-use agreement governs CARDIAG.zip? Does it permit research use, commercial model training, model-weight distribution, and derivative datasets?
2. Does each sample ID identify a patient, study, angiographic run, or frame? How are repeated studies and multiple frames linked?
3. Are the provided train/validation/test splits patient-disjoint? Is there a patient-level manifest?
4. What are the mask encodings, class IDs, image dimensions, and meaning of uncertainty pixels?
5. Are all images and annotations cleared for redistribution and model development, and what attribution/citation is required?

## Safe next step

Seek written clarification from the dataset authors before any archive download. Once permission and patient/study hierarchy are confirmed, perform a metadata-only archive inventory first, then run the external image-mask pairing audit and a small visual annotation review. Do not train until the source-specific license gate, patient-level split gate, and mask-schema validation pass.

## References checked

- Zenodo record: https://zenodo.org/records/19958730
- Code repository README: https://github.com/cvlab-ai/cardiag-benchmark
- Code repository LICENSE: https://github.com/cvlab-ai/cardiag-benchmark/blob/master/LICENSE
- Paper: https://arxiv.org/abs/2607.22139
