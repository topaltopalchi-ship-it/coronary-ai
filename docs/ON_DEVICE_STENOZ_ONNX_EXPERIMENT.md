# On-device Stenoz ONNX experiment

## Purpose
Prepare the two public Stenoz PyTorch checkpoints for an Android on-device inference experiment. This is a research integration task; it does not establish clinical validity.

## Why ONNX Runtime
The official ONNX Runtime Android package can execute ONNX models on CPU and offers Android acceleration providers such as NNAPI/XNNPACK where supported. This avoids requiring a cloud GPU or a paid inference API for inference after the model files have been exported.

## Export
Run the exporter in a Python environment with internet access and the packages `torch`, `huggingface_hub`, and `onnx` installed:

```bash
python scripts/export_stenoz_onnx.py
```

It downloads the public MIT-licensed Stenoz checkpoints from Hugging Face and writes:
- `artifacts/stenoz_onnx/stenosis_unet.onnx`
- `artifacts/stenoz_onnx/vessel_unet.onnx`
- `artifacts/stenoz_onnx/export_manifest.json`

The initial export uses a fixed input shape of [1, 1, 512, 512]. The model output is logits; apply sigmoid in the Android inference layer to obtain a probability map.

## Required Android preprocessing
The Android implementation must be tested against the original Python preprocessing before use:
1. Decode the angiography frame as grayscale.
2. Reproduce the source model's min-max normalization: (pixel - min) / (max - min + 1e-6).
3. Reproduce the chosen 512x512 resize/padding policy exactly and document any geometric distortion.
4. Run ONNX Runtime and apply sigmoid to logits.
5. Map the output probability map back to the original image coordinates if letterboxing/padding is used.

Do not silently substitute a different resize policy; it changes the model input distribution.

## Safety and limitations
- Stenoz is trained for X-ray coronary angiography, not arbitrary medical images.
- The model card reports lesion recall of 95.7% but precision around 48.6% at its default operating point; false positives are common.
- The project authors describe it as research/demo software, not validated or certified for clinical diagnosis.
- Do not use its output for diagnosis, stent sizing, PCI/CABG decisions, or patient management.
- No patient name or patient identifier is required or sent. Process one frame at a time with a random frame ID.
- Do not package model weights into a production app until export parity, Android performance, licensing, and independent clinical validation are reviewed.

## Acceptance tests still required
1. Export succeeds for both checkpoints.
2. ONNX checker passes (performed by the exporter).
3. Compare PyTorch and ONNX outputs on the same sample (numerical tolerance to be defined).
4. Integrate the ONNX Runtime Android dependency in a research branch.
5. Run on a real Android device and measure latency and memory.
6. Compare masks/heatmaps with the original Python implementation.
