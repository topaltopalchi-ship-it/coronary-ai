# Coronary AI — dataset expansion plan

Last reviewed: 2026-12-16

## Objective

Increase the amount and diversity of coronary angiography training data without contaminating patient-level splits or silently converting weak annotations into pixel-level ground truth.

The existing binary U-Net is a **pixel-segmentation** model. Its training target must be a valid pixel mask paired with the exact source image. A lesion bounding box, a report statement, or an image-level diagnosis is not a segmentation mask.

## Existing dataset gate: keep fail-closed

The current audit found 997 train, 200 validation, and 300 test images, each with a paired mask. It also found three exact-duplicate groups within train, 455 cross-split near-duplicate candidates, and no patient identifier column in the manifest. The technical training gate must remain blocking until patient-level separation can be demonstrated and near-duplicate candidates are reviewed. Do not delete or reassign files automatically.

## Candidate public sources and the task each can support

### CADICA (42 patients)

- Source: https://data.mendeley.com/datasets/p9bpx9ctcv/5
- Contains angiography frame PNGs, patient/video folder identifiers, selected-frame lists, lesion/non-lesion video lists, clinical metadata, and manually annotated lesion bounding boxes.
- Use it first for a **separate lesion-detection / localization dataset**, not as exact U-Net lumen masks.
- Preserve patient ID (\`pX\`), video ID (\`vY\`), frame ID, original path, and annotation category. Split by patient before creating derived frame samples.
- The current Mendeley V5 page lists CC BY 4.0. Retain attribution and the exact version/source URL in the dataset registry.

### Angiographic Dataset for Stenosis Detection (ADSD; 100 patients)

- Source: https://data.mendeley.com/datasets/ydrm75xywg/3
- The dataset page describes 8,325 grayscale angiography images from 100 patients and bounding-box labels around stenotic regions.
- Use it for a separate detection/localization task after inspecting the downloaded archive and its actual annotation files.
- Do not treat bounding boxes as lumen masks. The source description indicates the selected images contain stenotic vessels; a separate, representative non-stenosis set is therefore needed for a balanced detector.
- Preserve patient identifiers and split by patient. The Mendeley V3 page lists CC BY 4.0; retain attribution and source/version metadata.

### Additional pixel-mask sources for vessel segmentation (not stenosis masks)

These sources are more directly relevant to **coronary-vessel segmentation**. Their masks label vessels, not necessarily stenotic lesions. They can support a separate vessel-segmentation model or cautious encoder pretraining, but must not be mixed as if their masks were stenosis masks.

- **DCA1**: 134 X-ray coronary angiograms (300×300 grayscale PGM) with expert-prepared vessel masks. Mendeley listing: https://data.mendeley.com/datasets/4wvf54td8d/1 (CC BY 4.0). The dataset has no patient identifiers according to a 2026 paper, so patient-level independence cannot be verified; treat it as a limited auxiliary source, not a clean independent test cohort.
- **ICA**: 616 X-ray angiography images and 616 vessel masks from 99 patients (405 LCA, 211 RCA), described in a 2025 segmentation study. The cited public source is https://github.com/MIILab-MTU/ICA_NJ_BinarySeg. Verify the repository's current license, data terms, and actual patient metadata before downloading or use.
- **XCAD**: 126 expert-annotated angiograms with vessel masks (512×512) are reported in the literature. Confirm the authoritative source and license before ingestion. Do not count its additional mask-free frames as labeled segmentation samples.
- **FS-CAD**: 50 finely annotated angiograms are described as suitable for fine-tuning or quantitative evaluation. Confirm access terms and exact release files before use; the small sample is better suited to fine-tuning/evaluation than as a large training expansion.

**Task separation:** DCA1, ICA, XCAD, and FS-CAD provide vessel-mask supervision. The existing `stenosis_binary_dataset` is a stenosis-mask task. A safe strategy is to train/validate a vessel-segmentation branch or use vessel data for encoder pretraining, then fine-tune the stenosis model only on verified stenosis masks. Do not combine their binary masks in one target directory without an explicit label ontology and task-aware model design.

### AngioCAD and report-linked sources

Potentially useful for artery-level labels, reports, and video-level tasks, but they do not replace pixel masks. Confirm access terms, licensing, patient-level metadata, and label schema before ingestion.

## Required normalized metadata

Every imported item must preserve, where available:

- \`source_dataset\`, \`source_version\`, \`source_url\`, \`license\`
- \`patient_id\`, \`study_id\`, \`video_id\`, \`frame_id\`
- \`original_relative_path\`, \`image_sha256\`
- \`split\` (assigned at patient level)
- \`task\` (\`segmentation\`, \`detection\`, \`classification\`, or \`report_alignment\`)
- \`annotation_type\` (\`pixel_mask\`, \`bounding_box\`, \`image_label\`, or \`report_label\`)
- \`annotation_path\`, \`label_schema_version\`
- \`deidentification_status\` and \`rights_review_status\`

Never infer a missing patient ID from filenames unless the source documentation explicitly defines that convention.

## Training policy

1. Keep the current U-Net segmentation dataset isolated from detection-only sources.
2. Add CADICA and ADSD to a separate detection pipeline only after archive inspection and schema validation.
3. Add to U-Net segmentation only data with trustworthy pixel-level vessel/lumen masks and documented provenance.
4. Assign train/validation/test by patient, never by individual frame.
5. Run exact and perceptual duplicate checks across all source datasets after harmonizing image hashes; review near-duplicate candidates before training.
6. Keep an untouched external test cohort. Do not tune thresholds or augmentation against it.
7. Record source versions, licenses, counts, patient counts, annotation types, and preprocessing in every training run.
8. Do not start a paid GPU job or download multi-gigabyte archives to a metered runner without explicit cost approval.

## Immediate next technical step

First resolve the existing dataset gate. In parallel, obtain and inspect the ICA/DCA1/XCAD/FS-CAD files and their license/metadata for a separate vessel-segmentation stream. For lesion localization, inspect CADICA annotation text samples and then implement a CADICA-to-COCO detection importer. Do not merge vessel masks or lesion boxes into the existing stenosis-mask directory. Inspect the ADSD archive separately before writing its importer because its archive layout has not yet been verified.

## Important limitation

Automated integrity checks can detect missing pairs and likely leakage; they cannot prove that masks are anatomically correct, that two studies belong to different people, or that an annotation is clinically valid. Clinical validation remains a separate requirement.
