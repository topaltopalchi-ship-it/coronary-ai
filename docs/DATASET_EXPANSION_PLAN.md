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

Obtain and inspect the CADICA archive structure and a small sample of its annotation text files. Then implement and test a CADICA-to-COCO detection importer that preserves patient/video/frame identifiers. Do not merge those bounding boxes into the U-Net mask directory. Inspect the ADSD archive separately before writing its importer because its archive layout has not yet been verified.

## Important limitation

Automated integrity checks can detect missing pairs and likely leakage; they cannot prove that masks are anatomically correct, that two studies belong to different people, or that an annotation is clinically valid. Clinical validation remains a separate requirement.
