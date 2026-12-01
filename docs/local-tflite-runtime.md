# CORONARY AI — Local TensorFlow Lite runtime

This document describes the on-device TensorFlow Lite interpreter boundary and its lifecycle/verification layer.

- Models are read only from app-private/local files; no URL, HTTP client, API key, model download, telemetry, or cloud inference is included.
- SHA-256 and file-size checks run before load; mapped bytes are hashed again immediately before interpreter creation.
- Accepted input: one FLOAT32 NHWC RGB tensor with shape [1,height,width,3], normalized to [0,1].
- Accepted output: one FLOAT32 tensor whose complete shape must exactly match the installed model descriptor. This supports both small output vectors and spatial segmentation tensors such as [1,height,width,classes].
- Output values remain raw FLOAT32 values. Their meaning (logits, probabilities, or another representation) must be declared and handled by a model-specific post-processor.
- The frame preprocessor records the exact source-to-model letterbox geometry (scaled content size and padding) in frame provenance.
- Spatial masks are reprojected to the original source-frame pixel grid before the offline pipeline exposes a geometry-ready mask or runs skeletonization. If transform metadata is absent or inconsistent, source-frame projection is rejected rather than guessing coordinates.
- Millimetre measurements still require a separately approved calibration tied to the same source frame and imaging plane; reprojection only restores pixel coordinates.
- The coronary segmentation adapter additionally requires an explicit, version-bound class-role mapping before it interprets a channel as vessel lumen.

Runtime results always carry researchOnly=true and clinicalInterpretationAllowed=false.

No trained coronary angiography model weights are included. The runtime and synthetic unit-test fixtures are infrastructure only—not an LAD/LCX/RCA detector, QCA system, stenosis measurement system, or clinical recommendation engine. Clinical use requires an independently trained and validated model, documented preprocessing, external validation, calibration, and regulatory review.
