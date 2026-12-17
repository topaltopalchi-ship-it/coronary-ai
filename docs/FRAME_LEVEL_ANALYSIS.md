# Frame-level coronary analysis contract

## Required behavior
- Analyze every angiography frame as a separate input and preserve a separate result for it.
- Never use a patient's name as a model input, identifier, or result field.
- Give every frame its own anonymous `frame_id`; retain the source image reference and model version for traceability.
- Keep the frame's findings, image-quality status, and uncertainty attached to that frame. Do not overwrite one frame with another frame's result.
- If frames belong to a known study, an optional pseudonymous group token may link them. It must not contain a name or direct identifier.
- Any later cine/study summary is an additional layer; it must not replace the individual frame results.

## Important separation
Independent inference per frame does not mean mixing related frames across training and evaluation. When reliable de-identified patient/study identifiers exist, all frames from one patient or study must remain in one data split to reduce data leakage. If those identifiers are unavailable, patient-level independence cannot be claimed.

## Current implementation boundary
`scripts/frame_analysis_contract.py` creates and validates the anonymous per-frame result record. It is a data-contract component, not a trained detector or stenosis measurement engine. The current U-Net training script still trains segmentation masks and does not yet identify coronary artery names, quantify stenosis percentage, or produce clinically validated findings.

## Safety
All outputs remain research results requiring qualified clinical review. A frame-level result must not be treated as a diagnosis or treatment recommendation.
