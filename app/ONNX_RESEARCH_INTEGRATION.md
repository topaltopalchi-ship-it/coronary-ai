# Stenoz ONNX Android integration (research)

The Android module now declares ONNX Runtime and contains a local inference wrapper.

Before enabling this engine in the user interface, the integration must:
- Match the original Stenoz grayscale normalization and padding exactly.
- Copy the two ONNX files into app-private storage from a verified, versioned source.
- Verify CPU inference on representative anonymized angiography frames.
- Keep outputs marked as research-only and avoid displaying unsupported clinical conclusions.

The current Kotlin wrapper returns pixel probability maps only. It does not identify coronary segments, calculate a validated stenosis percentage, or recommend treatment.
