# Deploy the Coronary AI research teacher on Modal

This is an alternative hosting adapter for the existing FastAPI/Gradio teacher service. It does not provide a coronary model and does not make the endpoint clinically capable.

## Why Modal for the first remote smoke test

Modal's Starter plan currently lists $30/month in compute credits. It supports HTTP web functions and custom Python containers, including GPU-backed functions. Credits are limited; this is not unlimited free GPU hosting. The deployment in this branch starts with a capped CPU container for low-cost API/authentication testing. Do not enable a GPU until a reviewed model adapter and weights are ready.

Official references:
- https://modal.com/pricing
- https://modal.com/docs/sdk/py/latest/fastapi_endpoint
- https://modal.com/docs/cli/latest/deploy

## One-time setup

Run these commands from the repository root on a computer with Python:

```bash
python -m pip install modal
modal setup
```

Create a Modal Secret. Replace the placeholder locally; never paste the value into ChatGPT, GitHub, source files, or the APK:

```bash
modal secret create coronary-ai-teacher CORONARY_TEACHER_API_KEY=REPLACE_WITH_A_LONG_RANDOM_SECRET
```

Deploy:

```bash
modal deploy teacher_service/modal_app.py
```

Modal prints the deployed HTTPS URL. Save that URL; it is not a secret.

## Android build configuration

Build the app with the deployed base URL:

```bash
./gradlew assembleDebug -PCORONARY_TEACHER_BASE_URL=https://YOUR-MODAL-APP-URL
```

Use the exact HTTPS URL printed by Modal. The bearer key is entered at runtime by an authorized tester and is not embedded in the APK.

## What to expect before model installation

The API route is intentionally fail-closed. With a valid secret but no approved model adapter, a valid image request returns HTTP 503 with `MODEL_NOT_CONFIGURED`. That is a successful connectivity/authentication smoke test, but it is **not AI inference**.

The Gradio browser UI is also mounted in this app; the Android app uses `POST /api/v1/predict`.

## Model activation is a separate gate

Do not set `CORONARY_MODEL_ADAPTER` until all of these exist:
- a coronary-specific adapter implementing `predict(rgb_uint8)`;
- verified weights and immutable model revision;
- matching preprocessing and output geometry contract;
- reproducible evaluation on a patient-separated locked test set;
- explicit research-use approval.

Model weights and patient datasets must not be committed to Git. Use protected storage and a Modal Secret/Volume or another controlled source. A generic language model is not a substitute for calibrated angiographic image analysis.

## Limits and safety

- This initial deployment uses at most one CPU container (2 CPU / 4 GiB) and scales down after idle time.
- It is a research/demo endpoint, not a production or clinical service.
- Do not upload identifiable patient images or DICOM files.
- A server response must never be treated as a diagnosis, stenosis measurement, SYNTAX score, or treatment recommendation until the relevant model and measurement pipeline have been independently validated.
