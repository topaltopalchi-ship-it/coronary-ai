# SYNTAX Voice — Technical Plan (Phase 1)

## Product decision
Build an offline-first, bilingual (Persian + English medical terminology), hybrid voice-and-screen assistant for:
- Original anatomical SYNTAX Score I
- Original clinical SYNTAX Score II (the model with 4-year PCI vs CABG mortality estimates)

Do not confuse original SYNTAX Score II with SYNTAX Score II 2020. They are different models. Phase 1 targets the original Score II only.

## Hardware and deployment
- Android client: Samsung Galaxy A34. Microphone, speaker, touch UI, review/edit recognized text.
- Local compute host: HP laptop, Intel Core i3 13th gen, 8 GB RAM, 512 GB storage.
- Phone and laptop communicate over the same private Wi-Fi network. No cloud, no paid API, no internet dependency at runtime.
- Keep the data model and scoring engine independent of the speech engine so voice recognition can be replaced without changing medical calculations.

## Proposed local stack
- Android: Kotlin + Jetpack Compose.
- Speech-to-text candidate: Vosk small Farsi model and Vosk English model, evaluated separately. Persian support exists, but medical-term accuracy is not assumed.
- Dialogue: deterministic state machine; ask one question at a time; branch based on answers; repeat/clarify when confidence is low.
- Text-to-speech: Android local TTS where an installed offline voice is available; otherwise recorded prompts / on-screen prompts are the fallback. Offline Persian TTS availability must be checked on the actual A34.
- Scoring: deterministic, versioned Kotlin calculation module. No LLM is allowed to invent or infer missing clinical/angiographic fields.
- Storage: local-only; pseudonymous case ID by default; no patient name or national identifier in test fixtures.

## Medical workflow
1. Select model: Score I, Score II, or both.
2. Select language: Persian prompts with English medical terms, or English prompts.
3. Record dominance (Right / Left; the original algorithm does not provide co-dominance as a selectable category).
4. Register each qualifying lesion and all involved coronary segments.
5. For each lesion, collect the algorithm's required morphology: total occlusion and its subquestions; trifurcation; bifurcation/Medina and angle; aorto-ostial location; severe tortuosity; length >20 mm; heavy calcification; thrombus; diffuse disease/small vessels.
6. Apply the published eligibility rule: stenosis >50% in a vessel >1.5 mm. Exact boundary wording must be resolved against the adopted reference/tutorial before clinical release.
7. For original Score II, collect age, creatinine clearance, LVEF, unprotected left-main disease, peripheral vascular disease, sex, COPD, plus anatomical Score I.
8. Show a review screen with every recognized/entered field. Require clinician confirmation before calculating.
9. Produce an auditable report: score, lesion-by-lesion contribution, missing/uncertain fields, algorithm version, and explicit statement that the output is decision support, not an autonomous treatment recommendation.

## Accuracy and safety gates
- Do not display a numerical score until the scoring implementation is checked against the official calculator/tutorial or a licensed authoritative reference and a curated set of test cases.
- Unit tests must cover each lesion feature, branch condition, segment weighting, and aggregation.
- Independent double scoring by experienced clinicians is required for a clinical validation set. Measure exact agreement and absolute score differences.
- Voice recognition errors must be visible and correctable. Never silently accept a low-confidence value.
- Score II mortality estimates and PCI/CABG comparison must not be presented as a treatment decision. Heart Team / clinician judgment remains necessary.
- Confirm software licensing, source-data rights, privacy, and medical-device regulatory requirements before commercial or clinical deployment.

## Phase 1 deliverables
- This architecture and scope document.
- Typed bilingual interview data model and question catalogue.
- No clinical score calculation yet. This is deliberate: scoring is blocked until the complete segment weights, algorithm rules, and validation reference are verified.
- Next: build the hybrid interview screen and integrate offline speech recognition only after device-level Persian/English tests.
