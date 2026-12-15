# Automatic SYNTAX I pipeline — engineering stage 1

## User-selected product behavior

The intended product flow is automatic image analysis and automatic SYNTAX calculation. Routine use must not require the operator to manually enter lesions or approve each lesion before a score is computed.

This document records the first two engineering steps toward that behavior: a machine-output contract, a machine-only completeness/confidence gate, and a restricted adapter into the existing SYNTAX I research calculator. It does **not** claim that image inference is connected.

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
- It does not run a coronary image model; inference values in tests are synthetic fixtures.
- The adapter currently supports only lesions where CTO, bifurcation, trifurcation, aorto-ostial, severe tortuosity, heavy calcification, thrombus and double-ostium are all explicitly predicted ABSENT.
- It does not yet calculate the complete official SYNTAX I modifier set or support automatic advanced-feature parameter mapping.
- The adapter's numeric score is an engineering/research result, not a validated clinical score.
- A first adapter now calculates a score for the restricted simple-lesion subset, preserving `AUTOMATIC_MODEL` provenance in the result.
- The adapter blocks all currently enumerated advanced lesion modifiers when they are predicted present, instead of silently omitting their points.
- It blocks fractional stenosis percentages instead of rounding them across scoring boundaries.
- The existing manual specialist workflow remains available and keeps its original default provenance.

## Next engineering stages

1. Implement and validate model-specific post-processing that fills this envelope from vessel/lesion model outputs.
2. Add structured model evidence for CTO age/branch pattern, bifurcation Medina and branch diameters, trifurcation branches, ostial distance, tortuosity bend counts, and all other official modifiers.
3. Extend the scoring adapter to those features with a locked reference-case suite.
4. Connect the real inference models and report UI; no synthetic fixture should be mistaken for an image model result.
5. Add the online ZeroGPU teacher and Android offline student adapters against the same versioned contract.

## Safety and interpretation

A passing readiness gate means only that the machine prediction envelope is complete and above configured confidence thresholds. It is not proof that the predictions are correct, a clinical validation result, or authorization for patient-care decisions. Low-confidence cases remain blocked rather than receiving a fabricated score. Training data eligibility remains a separate, opt-in, consented and governed process.
