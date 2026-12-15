# Multi-label complication training (research only)

This training path is separate from the coronary lumen segmentation model.

## Frame manifest

One row represents one de-identified Still Image frame or one selected Cine frame. Required columns:

- `split,patient_id,case_id,source_id,frame_index,image_path`
- `view_identifier,cardiac_phase,adequate_visualization`
- `annotator_1,annotator_2,adjudication_status,protocol_version`
- `dissection_label,perforation_label,myocardial_bridge_label`

Each label must be `PRESENT`, `ABSENT`, `INDETERMINATE`, or `NOT_ASSESSABLE`. The latter two are excluded from that label's loss. Every row must have two distinct readers and `ADJUDICATED` status. An `ABSENT` label requires adequate visualization. All frames from one patient must remain in one split. Use pseudonymous patient tokens, never direct identifiers.

## Validate

```bash
python training/validate_complication_training_manifest.py --manifest /secure/data/complication_frames.csv
```

## Train and export

```bash
python -m pip install -r training/requirements.txt
python training/train_complication_classifier.py \
  --manifest /secure/data/complication_frames.csv \
  --output-dir /secure/output/complication-model \
  --epochs 40 --batch-size 8 --image-size 512
```

The exported TFLite model emits three independent logits in this exact order: dissection, perforation, myocardial_bridge. The metadata deliberately marks the model as NOT_CALIBRATED and has no thresholds. It must not be used by the app's review-flag adapter until a separate locked-cohort calibration record and independent validation are completed.

This is a research training scaffold, not a trained or clinically validated model. Training on synthetic or unreviewed data does not establish diagnostic performance. Do not upload identifiable DICOMs, images, or videos to public repositories or online services.
