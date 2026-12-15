# Automatic SYNTAX I pipeline — engineering stage 1

## User-selected product behavior

The intended product flow is automatic image analysis and automatic SYNTAX calculation. Routine use must not require the operator to manually enter lesions or approve each lesion before a score is computed.

This document records the first engineering step toward that behavior: a machine-output contract and a machine-only completeness/confidence gate. It does **not** claim that image inference or automatic scoring is already connected.

## Implemented in this stage

- A versioned prediction envelope records model ID, immutable model revision, source-image SHA-256, coronary dominance, left/right system coverage, lesion grouping, lesion candidates, and feature-level evidence.
- Every lesion requires predicted stenosis, reference vessel diameter, lesion length, and explicit evidence for each modifier signal currently enumerated in this first contract. This is not yet the complete official modifier schema.
- Each currently enumerated modifier signal must be explicitly PRESENT or ABSENT. UNCERTAIN or missing evidence blocks readiness; it is never silently interpreted as absent.
- Schema version is explicit; model revision must be a 40-character commit digest or a SHA-256 artifact digest.
- The default minimum confidence is 0.85 and can be set by the caller.
- The gate rejects missing provenance, mutable `latest` model tags, incomplete coronary-system coverage, unresolved lesion grouping, invalid measurements, duplicate lesion IDs, more than 12 lesions, and low-confidence features.
- No specialist-approval object or manual lesion-entry step is part of this new contract.

## What this stage does not do

- It does not run a coronary image model.
- The first contract does not yet carry all conditional SYNTAX feature details (for example CTO age/branch pattern, Medina pattern and branch diameters, ostial distance, and quantitative diffuse-disease observations). These must be added before the scoring adapter can be considered complete.
- It does not convert the new envelope into `SyntaxScoreIInput` or invoke `SyntaxScoreICalculator`.
- It does not produce a SYNTAX number.
- The current Android UI and existing research calculator are not yet connected to this contract.

## Next engineering stages

1. Implement and validate model-specific post-processing that fills this envelope from vessel/lesion model outputs.
2. Add explicit automatic feature extraction for all score modifiers, including temporal/contextual features that cannot be inferred reliably from a single still image.
3. Build a provenance-preserving adapter from a complete automatic inference to the existing SYNTAX I calculation domain without representing model output as specialist approval.
4. Validate the adapter against the official SYNTAX I rules and a locked reference-case suite, then connect the report UI.
5. Add the online ZeroGPU teacher and Android offline student adapters against the same versioned contract.

## Safety and interpretation

A passing readiness gate means only that the machine prediction envelope is complete and above configured confidence thresholds. It is not proof that the predictions are correct, a clinical validation result, or authorization for patient-care decisions. Low-confidence cases remain blocked rather than receiving a fabricated score. Training data eligibility remains a separate, opt-in, consented and governed process.
