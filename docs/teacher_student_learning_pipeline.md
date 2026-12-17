# External-teacher → U-Net learning pipeline (research only)

## Current state
The Android app currently runs the bundled Stenoz ONNX models locally. It does
not yet call an external coronary-analysis service and does not export images,
masks, or teacher results to a server. Therefore no automatic learning loop is
active yet.

## Intended data flow
1. A future teacher adapter returns an image-aligned vessel/stenosis mask and
   confidence metadata for one angiographic frame.
2. The app/backend assigns a random `study_group_id` shared by frames from the
   same study. It must not be a patient name, medical-record number, phone
   number, or other direct identifier.
3. A quality gate marks technically acceptable results. Confidence is only a
   preliminary filter, not proof that a pseudo-label is correct.
4. Store image and mask in a private data location, never in this public Git
   repository. Keep failed/low-confidence samples quarantined.
5. Run `scripts/prepare_teacher_queue.py` to validate a local JSONL queue and
   create a CSV manifest. The script requires confidence >= 0.90 by default,
   successful inference, a passed quality flag, readable files, safe paths,
   unique sample IDs, and at least five distinct study groups.
6. Run `scripts/train_unet_teacher_student.py` on a suitable private training
   machine. It creates a candidate checkpoint only; it does not overwrite the
   app's production ONNX assets.
7. Compare candidate against the fixed, patient/study-separated validation and
   held-out test sets. Export a new ONNX model only after independent review,
   regression tests, and clinical validation.

## Queue input format
One JSON object per line, with these fields:

- `sample_id`: random unique sample identifier
- `study_group_id`: random stable grouping key for one study
- `image_path`, `mask_path`: paths relative to the private data root
- `teacher_model`: exact teacher model/version
- `confidence`: numeric value from 0 to 1
- `inference_status`: must be `success`
- `quality_passed`: must be boolean `true`

Example (paths are illustrative only; never place patient data in this repo):

```json
{"sample_id":"s_001","study_group_id":"g_anon_01","image_path":"images/frame_001.png","mask_path":"masks/frame_001.png","teacher_model":"teacher-name@version","task":"stenosis","confidence":0.97,"inference_status":"success","quality_passed":true}
```

## Important limitations
- No teacher service is connected by this change.
- No real images or masks are included.
- GitHub Actions is not configured to train on private medical data.
- Free GPU availability is not guaranteed; Cloudflare Workers AI is an
  inference service, not a PyTorch U-Net training environment.
- The training script rejects a manifest whose task does not match `--task`.\n- Automatic candidate promotion is intentionally disabled. A high teacher
  confidence score does not establish clinical correctness.
- Do not upload identifiable patient data to GitHub or an unapproved public
  service. Use an appropriately secured, authorized environment.
