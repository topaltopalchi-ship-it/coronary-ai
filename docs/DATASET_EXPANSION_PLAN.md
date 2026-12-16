# Coronary AI — dataset expansion plan

Last reviewed: 2026-12-16

## Objective

Increase the amount and diversity of coronary angiography training data without contaminating patient-level splits or silently converting weak annotations into pixel-level ground truth.

The existing binary U-Net is a **pixel-segmentation** model. Its training target must be a valid pixel mask paired with the exact source image. A lesion bounding box, a report statement, or an image-level diagnosis is not a segmentation mask.

## Existing ARCADE dataset gate: patient-level limitation confirmed

The current audit found 997 train, 200 validation, and 300 test images, each with a paired mask. It also found three exact-duplicate groups within train, 455 cross-split near-duplicate candidates, and no patient identifier column in the manifest.

A further source review changes the interpretation of this blocker: the public ARCADE release provides fixed train/validation/test image partitions and COCO image IDs, but does not provide patient-level or sequence-level identifiers. A 2026 independent study explicitly notes that patient-wise or sequence-wise partitioning cannot be performed on the public ARCADE release for this reason (https://pmc.ncbi.nlm.nih.gov/articles/PMC13582580/). The original ARCADE paper describes images extracted from DICOM recordings and the published split structure, but does not supply a patient-ID mapping in the public image annotations (https://www.nature.com/articles/s41597-023-02871-z).

Therefore, **patient-level independence cannot be proven or reconstructed reliably from the current ARCADE files alone**. Do not invent patient IDs from numeric filenames or image IDs. Keep the strict gate blocking claims of patient-independent evaluation. The official split may be retained for a clearly labelled *ARCADE benchmark reproduction / exploratory experiment* only if a separate, explicitly approved policy permits it; such results must disclose that patient/sequence independence is unknown and must not be presented as patient-level generalization. The current V2 trainer remains fail-closed until that policy is deliberately changed and reviewed.

The three exact-duplicate groups and 455 cross-split perceptual-near-duplicate pairs still require a non-destructive review. Perceptual similarity is a screening signal, not proof of same patient or even duplicate source frame. Do not delete, move, or reassign files automatically. A clean duplicate review cannot solve the missing patient/sequence metadata problem.

## Candidate public sources and the task each can support

### CADICA (42 patients)

- Source: https://data.mendeley.com/datasets/p9bpx9ctcv/5
- Contains angiography frame PNGs, patient/video folder identifiers, selected-frame lists, lesion/non-lesion video lists, clinical metadata, and manually annotated lesion bounding boxes.
- Use it first for a **separate lesion-detection / localization dataset**, not as exact U-Net lumen masks.
- Preserve patient ID (`pX`), video ID (`vY`), frame ID, original path, and annotation category. Split by patient before creating derived frame samples.
- The current Mendeley V5 page lists CC BY 4.0. Retain attribution and the exact version/source URL in the dataset registry.

### CADICA archive schema and ingestion gate

The current Mendeley Data V5 description (5 November 2025) confirms CC BY 4.0 and describes 42 patients. The archive includes `metadata.xlsx`, `selectedVideos/`, and `nonselectedVideos/`; under each cohort are `pX/vY/input/` frame PNGs, `pX_vY_selectedFrames.txt`, and, for lesion-positive videos, `groundtruth/` text files. The description states bounding boxes use `[x,y,w,h]` coordinates and each row also includes a category. It does not make it safe to guess the category column's exact encoding without inspecting sample files.

- Preserve `pX` as the patient grouping key and `vY` as the video key. Split by patient, not by frame or video.
- Do not read or export `metadata.xlsx` in the image-ingestion audit; it contains clinical patient information that is not needed to build a box detector.
- The new `scripts/audit_cadica_structure.py` performs a conservative inventory of patient/video/frame relationships, selected-frame references, annotation-file references, empty annotation files, and basic counts. It intentionally does not interpret box classes or convert labels to COCO.
- The tool reports whether `metadata.xlsx` exists but never reads it. It does not establish clinical correctness, rights beyond the cited dataset version, or patient identity beyond the source's own pX folder structure.
- Source/version: https://data.mendeley.com/datasets/p9bpx9ctcv/5 (DOI 10.17632/p9bpx9ctcv.5; CC BY 4.0).

Run after obtaining and extracting the archive:
`python scripts/audit_cadica_structure.py --root /path/to/CADICA --output cadica_audit.json`

Only after a clean structural report should we inspect a small sample of raw annotation rows, confirm category encoding from the dataset paper/authors, and write a COCO exporter. The exporter must keep patient/video/frame identifiers and preserve the original box values for traceability.

### Angiographic Dataset for Stenosis Detection (ADSD; 100 patients)

- Source: https://data.mendeley.com/datasets/ydrm75xywg/3
- The dataset page describes 8,325 grayscale angiography images from 100 patients and bounding-box labels around stenotic regions.
- Use it for a separate detection/localization task after inspecting the downloaded archive and its actual annotation files.
- Do not treat bounding boxes as lumen masks. The source description indicates the selected images contain stenotic vessels; a separate, representative non-stenosis set is therefore needed for a balanced detector.
- Preserve patient identifiers and split by patient. The Mendeley V3 page lists CC BY 4.0; retain attribution and source/version metadata.

### ICA repository inspection — verified file inventory (2026-12-16)

The public GitHub repository `MIILab-MTU/ICA_NJ_BinarySeg` was inspected through its recursive Git tree:

- `V1.0/ICA_PNG/`: **616 PNG images**, 141,135,358 bytes total.
- `V1.0/label/`: **616 PNG masks**, 6,175,522 bytes total.
- The recursive tree contains 1,236 entries and is not truncated.
- The first image and mask examples use matching filenames (for example `nj_100_1_LCA_RAO.png`), but the full set still requires a one-to-one filename audit and visual sample review before use.
- The repository README cites the 2021 paper, which reports **314 invasive coronary angiograms from 99 patients**. This is not the same as the 616 PNG file count: multiple views/images may belong to the same patient.
- The GitHub repository API reports `license: null`, and no LICENSE file is present in the repository tree. Public visibility is not a reuse license. **Do not download into the training corpus, redistribute, or train commercially until permission/license terms are clarified with the authors or rights holder.**
- The README does not document a formal patient-ID parsing specification. Filenames appear to contain an `nj_<number>` identifier, but do not treat that token as a verified patient ID until the authors' naming convention is confirmed.

Source repository: https://github.com/MIILab-MTU/ICA_NJ_BinarySeg
Paper: https://doi.org/10.1016/j.compbiomed.2021.104667

### Additional pixel-mask sources for vessel segmentation (not stenosis masks)

These sources are more directly relevant to **coronary-vessel segmentation**. Their masks label vessels, not necessarily stenotic lesions. They can support a separate vessel-segmentation model or cautious encoder pretraining, but must not be mixed as if their masks were stenosis masks.

- **DCA1**: 134 X-ray coronary angiograms (300×300 grayscale PGM) with expert-prepared vessel masks. Mendeley listing: https://data.mendeley.com/datasets/4wvf54td8d/1 (CC BY 4.0). The dataset has no patient identifiers according to a 2026 paper, so patient-level independence cannot be verified; treat it as a limited auxiliary source, not a clean independent test cohort.
- **ICA**: The public repository file inventory confirms 616 image PNGs and 616 mask PNGs. The cited 2021 paper reports 314 angiograms from 99 patients; these counts refer to different units and must not be conflated. The repository has no declared license and no formal patient-ID naming specification. Do not use the files until rights and naming conventions are clarified.
- **XCAD**: 126 expert-annotated angiograms with vessel masks (512×512) are reported in the literature. Confirm the authoritative source and license before ingestion. Do not count its additional mask-free frames as labeled segmentation samples.
- **FS-CAD**: 50 finely annotated angiograms are described as suitable for fine-tuning or quantitative evaluation. Confirm access terms and exact release files before use; the small sample is better suited to fine-tuning/evaluation than as a large training expansion.

**Task separation:** DCA1, ICA, XCAD, and FS-CAD provide vessel-mask supervision. The existing `stenosis_binary_dataset` is a stenosis-mask task. A safe strategy is to train/validate a vessel-segmentation branch or use vessel data for encoder pretraining, then fine-tune the stenosis model only on verified stenosis masks. Do not combine their binary masks in one target directory without an explicit label ontology and task-aware model design.

### Further angiography sources checked (2026-12-16)

- **CARDIAG (X-ray coronary angiography)**: Zenodo record describes 644 data points with original X-rays, SYNTAX segment labels, expert uncertainty masks, catheter masks, stenosis masks, supplementary keyframes, and acquisition geometry. The data archive is about 4.6 GB. This is highly relevant to Coronary AI and could support a task-aware multi-class segmentation model, but the Zenodo record's Rights/License field is blank. **The linked GitHub repository contains an MIT LICENSE for its software; that does not license the separately hosted CARDIAG dataset.** Do not download into the training corpus or train until the dataset rights holder confirms permitted use. The public summary also does not prove that sample IDs are patient IDs or that splits are patient-disjoint. A detailed review and author-question checklist is recorded in [CARDIAG_SOURCE_REVIEW.md](CARDIAG_SOURCE_REVIEW.md). Sources: https://zenodo.org/records/19958730; code: https://github.com/cvlab-ai/cardiag-benchmark.
- **SqCS**: a 2025 paper reports 58 cases, 340 angiography sequences, and 10,484 frames with fine vessel annotations. The paper explicitly says the cases were collected from two hospitals and describes the lack of publicly available sequence-segmentation datasets; no public data download was identified. This is a collaboration/request-to-authors lead, not an immediately downloadable source. Source: https://doi.org/10.1016/j.compmedimag.2025.102540.
- **ImageCAS-X**: 800 scans with voxel-wise coronary lumen and segment labels under CC BY 4.0, but this is coronary CT angiography (CCTA), not invasive X-ray angiography. Keep it out of the X-ray U-Net training set. It could be a separate CT research stream only if Coronary AI later supports CCTA. Latest checked version: https://zenodo.org/records/23894668.
- **ARCADE**: already forms the basis of the current 1,497-image/1,497-mask dataset; it should not be counted again as a new source. Its source article describes two 1,500-image tasks and states the data are CC0. Source: https://zenodo.org/records/10390295.

### AngioCAD and report-linked sources

Potentially useful for artery-level labels, reports, and video-level tasks, but they do not replace pixel masks. Confirm access terms, licensing, patient-level metadata, and label schema before ingestion.

## Required normalized metadata

Every imported item must preserve, where available:

- `source_dataset`, `source_version`, `source_url`, `license`
- `patient_id`, `study_id`, `video_id`, `frame_id`
- `original_relative_path`, `image_sha256`
- `split` (assigned at patient level)
- `task` (`segmentation`, `detection`, `classification`, or `report_alignment`)
- `annotation_type` (`pixel_mask`, `bounding_box`, `image_label`, or `report_label`)
- `annotation_path`, `label_schema_version`
- `deidentification_status` and `rights_review_status`

Never infer a missing patient ID from filenames unless the source documentation explicitly defines that convention.

## Training policy

1. Keep the current U-Net segmentation dataset isolated from detection-only sources.
2. Add CADICA and ADSD to a separate detection pipeline only after archive inspection and schema validation.
3. Add to U-Net segmentation only data with trustworthy pixel-level vessel/lumen masks and documented provenance.
4. For sources with patient/study/sequence identifiers (for example CADICA's documented pX/vY hierarchy), assign train/validation/test by patient before deriving frames. For ARCADE, disclose that the public release lacks patient/sequence IDs; never claim a patient-wise split.
5. Run exact and perceptual duplicate checks across all source datasets after harmonizing image hashes; review near-duplicate candidates before training. For ARCADE, retain the official split for benchmark comparability, but disclose unresolved possible cross-split related frames.
6. Keep an untouched external test cohort with documented patient-level grouping whenever possible. Do not tune thresholds or augmentation against it.
7. Record source versions, licenses, counts, patient/study/sequence counts (or explicitly mark them unavailable), annotation types, and preprocessing in every training run.
8. Do not start a paid GPU job or download multi-gigabyte archives to a metered runner without explicit cost approval.

## Immediate next technical step

First resolve the existing dataset gate. For additional invasive X-ray segmentation data, prioritize rights clarification for ICA and CARDIAG, and contact the SqCS authors about research access. Do not substitute ImageCAS-X CT scans into the X-ray model. Obtain and inspect DCA1/XCAD/FS-CAD files and their license/metadata only after confirming reuse terms. For lesion localization, inspect CADICA annotation text samples and then implement a CADICA-to-COCO detection importer. Do not merge vessel masks or lesion boxes into the existing stenosis-mask directory. Inspect the ADSD archive separately before writing its importer because its archive layout has not yet been verified.

## Important limitation

Automated integrity checks can detect missing pairs and likely leakage; they cannot prove that masks are anatomically correct, that two studies belong to different people, or that an annotation is clinically valid. Clinical validation remains a separate requirement.
