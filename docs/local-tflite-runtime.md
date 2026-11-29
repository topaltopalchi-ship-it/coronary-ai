# CORONARY AI — Local TensorFlow Lite runtime

This commit adds an on-device TensorFlow Lite interpreter boundary and its lifecycle/verification layer.

- Models are read only from app-private/local files; no URL, HTTP client, API key, model download, telemetry, or cloud inference is included.
- SHA-256 and file-size checks run before load; mapped bytes are hashed again immediately before interpreter creation.
- Accepted input: FLOAT32 NHWC RGB [1,height,width,3], normalized to [0,1].
- Accepted output: FLOAT32 vector with one score per manifest label.
- Runtime results always carry researchOnly=true and clinicalInterpretationAllowed=false.

No trained coronary angiography model weights are included. This is runtime infrastructure, not an LAD/LCX/RCA detector or stenosis measurement system. Clinical use requires an independently trained and validated model, documented preprocessing, external validation, calibration, and regulatory review.
