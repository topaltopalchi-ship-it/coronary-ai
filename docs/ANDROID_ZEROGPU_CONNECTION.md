# Android ↔ ZeroGPU connection status

This branch adds the Android-side HTTPS transport boundary. It is not a live service connection yet.

## Android client
- Adds INTERNET permission and `ZeroGpuTeacherClient`.
- Endpoint is injected through the Gradle property `CORONARY_TEACHER_BASE_URL`; no API token is embedded in the APK.
- Each call requires three explicit caller attestations: user opt-in, research authorization, and de-identification review.
- Sends only a bounded PNG frame plus schema/task/hash/dimensions. No DICOM headers, patient identifiers, filenames, or notes are sent.
- Verifies response schema, source SHA-256, dimensions, model ID/revision, and proposal envelope.
- HTTPS only; bounded timeouts; explicit unavailable/error results. No fallback to fabricated output.

## Still required before live connection
1. Deploy the matching `POST /api/v1/predict` endpoint on the Hugging Face Space.
2. Configure a reviewed coronary-specific adapter and immutable model revision in Space secrets.
3. Set `CORONARY_TEACHER_BASE_URL` at build time to the deployed Space base URL.
4. Merge the transport and consent UI changes in dependency order after review and passing CI.
5. Run contract, network, privacy, and end-to-end tests against the deployed Space.

The existing Gradio `/predict` scaffold is not this REST endpoint. Until the matching endpoint and model are deployed, requests will fail closed and no medical inference is available. Research use only; not for diagnosis or treatment.


## Explicit Android consent UI
- The active captured-frame screen now presents three unchecked-by-default confirmations: user opt-in, research/institutional authorization, and de-identification review.
- The remote request button remains disabled until all three are checked and no request is in progress.
- Only a copy of the currently displayed still frame is submitted; the original captured frame remains local.
- The UI displays remote failures as failures and does not synthesize a fallback result.
- A returned proposal is shown only with model ID/revision and an explicit research-only warning; it is not interpreted as a diagnosis.
- This UI does not make the server or model available. The remote REST endpoint and validated coronary model must still be deployed/configured before a successful proposal can be returned.


## Access control
The Android REST endpoint requires an `Authorization: Bearer ...` header. Configure `CORONARY_TEACHER_API_KEY` as a Hugging Face Space Secret; never commit it to GitHub or bake it into the APK. The Android research panel accepts the matching token at runtime in memory only. If the Space secret is absent or the token is invalid, the service rejects the request before reading the image body. The token must be distributed to authorized testers through a separate secure channel.


## Build configuration
Pass the Space base URL as a Gradle project property when building the Android app, for example:

```bash
./gradlew assembleDebug -PCORONARY_TEACHER_BASE_URL=https://YOUR-SPACE-SUBDOMAIN.hf.space
```

Do not replace the placeholder with a made-up URL. Use the actual Space URL from the Hugging Face dashboard. The URL is not a secret; the bearer token is a secret and is entered at runtime by an authorized tester.
