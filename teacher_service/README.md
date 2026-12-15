---
title: Coronary AI Research Teacher
emoji: 🫀
colorFrom: blue
colorTo: indigo
sdk: gradio
sdk_version: 5.49.1
python_version: 3.10
app_file: app.py
pinned: false
---

# Coronary AI research teacher (fail-closed scaffold)

This directory is a Hugging Face Gradio Space scaffold. It is **not a functioning coronary analysis model** yet.

The endpoint intentionally returns `MODEL_NOT_CONFIGURED` until a coronary-specific model adapter, immutable model revision, weights, preprocessing contract, license review and validation evidence are supplied. It must never fabricate masks, vessel labels, stenosis percentages, SYNTAX scores or treatment advice.

## Deployment

1. Create a new Hugging Face Space using the Gradio SDK.
2. Select ZeroGPU hardware in Space settings (subject to account eligibility).
3. Copy the contents of this directory to the Space repository root.
4. Add the ZeroGPU `spaces` dependency from `requirements.txt`.
5. Configure and review a real model adapter before enabling inference.
6. Test the `/predict` Gradio API endpoint using de-identified research images only.

The free ZeroGPU quota is limited and queue-based. It is suitable for prototyping and research demonstrations, not guaranteed uptime or customer-scale production.

## Response

The endpoint returns a structured JSON envelope. Errors use stable codes such as `MODEL_NOT_CONFIGURED`, `INVALID_IMAGE`, and `INFERENCE_FAILED`. Successful results must include exact source dimensions and SHA-256, immutable model ID/revision, normalized coordinates, and research-only limitations.

Do not put Hugging Face access tokens or other secrets in this repository or Android APK. Use Space Secrets when required.
