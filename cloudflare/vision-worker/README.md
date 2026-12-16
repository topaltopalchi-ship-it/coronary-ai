# Coronary AI — free vision test bridge

This is an experimental image-description bridge using Cloudflare Workers AI
and `@cf/meta/llama-3.2-11b-vision-instruct`.

## Important limitations

- This is a general-purpose vision-language model, not a coronary angiography model.
- It must not be used to diagnose disease, quantify stenosis, size stents, calculate
  SYNTAX, or detect dissection, perforation, or myocardial bridging.
- Use only synthetic, public, or properly de-identified test images for this experiment.
  Do not upload identifiable patient images or DICOM studies.
- The worker does not persist images and does not log request bodies.
- The Cloudflare model page describes the model as zero-data-retention, but this does
  not replace institutional approval, patient consent, or a privacy review.
- Cloudflare Workers AI Free includes a daily 10,000-Neuron allowance. Requests fail
  when the free allowance is exhausted; this project does not enable paid billing.

## Setup

1. Create/sign in to a Cloudflare account and enable Workers AI on the Free plan.
2. Review and accept Meta's license and acceptable-use terms for the Llama vision model.
   Cloudflare documents an initial model request with prompt `agree`.
3. From this directory install dependencies: `npm install`.
4. Create a long random app access token and configure it as a Worker secret:
   `npx wrangler secret put APP_ACCESS_TOKEN`.
5. Deploy: `npm run deploy`.
6. The deployed worker exposes:
   - `GET /health` — health check, no inference.
   - `POST /v1/vision` — accepts JSON `{"image":"data:image/jpeg;base64,..." }`
     and requires `Authorization: Bearer <APP_ACCESS_TOKEN>`.

## Android connection

Enter the deployed Worker URL and the same app access token in the experimental
online test panel. The Cloudflare API token is never placed in the Android app.

## Free-plan guardrails

The Worker uses the Workers AI binding and does not configure paid billing. The
Cloudflare Free plan currently includes 10,000 Neurons/day. If that allowance is
exhausted, the inference call returns a generic 503 response. Do not upgrade billing
unless the project owner explicitly approves it.

<!-- Cloudflare Git integration build trigger; no runtime behavior change. -->
