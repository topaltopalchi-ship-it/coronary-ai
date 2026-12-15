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


## Android REST endpoint
This branch implements `POST /api/v1/predict` alongside the Gradio demo; the route becomes reachable only after this branch is deployed to the Hugging Face Space. It accepts JSON fields `schema_version`, `task`, `source_sha256`, `width`, `height`, `image_mime`, and base64-encoded `image_base64`. The SHA-256 is calculated over the exact uploaded PNG bytes. Successful responses echo the hash and dimensions and include immutable model ID/revision plus normalized regions. Errors are fail-closed and use stable error codes.

**Important:** Until `CORONARY_MODEL_ADAPTER` points to a reviewed, tested coronary-specific adapter with verified weights, the endpoint deliberately returns HTTP 503 / `MODEL_NOT_CONFIGURED`. This endpoint implementation does not itself supply or train an AI model. The Hugging Face Space must be deployed from this directory before Android can reach it.


The Python contract suite includes synthetic Android REST tests for byte-hash mismatch rejection, fail-closed `MODEL_NOT_CONFIGURED` behavior, and successful response provenance with a stub adapter. These tests do not validate clinical performance or a real coronary model.


## Access control
The Android REST endpoint requires an `Authorization: Bearer ...` header. Configure `CORONARY_TEACHER_API_KEY` as a Hugging Face Space Secret; never commit it to GitHub or bake it into the APK. The Android research panel accepts the matching token at runtime in memory only. If the Space secret is absent or the token is invalid, the service rejects the request before reading the image body. The token must be distributed to authorized testers through a separate secure channel.


### Upload limits
The REST route streams the request body with a 24 MiB total JSON limit and an 18 MiB decoded PNG limit. The Android client applies the same 18 MiB PNG ceiling before opening the network connection. Oversized/chunked requests are rejected while streaming rather than buffered without a bound.
