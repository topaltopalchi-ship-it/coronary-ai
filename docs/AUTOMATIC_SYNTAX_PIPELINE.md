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
- The adapter now maps structured evidence for CTO, bifurcation/Medina, trifurcation, aorto-ostial distance, proximal tortuosity counts, heavy calcification, thrombus and double-ostium into the existing rule calculator. These advanced paths have initial unit coverage but still require exhaustive reference-case validation.
- It does not yet calculate the complete official SYNTAX I modifier set or support automatic advanced-feature parameter mapping.
- The adapter's numeric score is an engineering/research result, not a validated clinical score.
- The study-level `CoronaryPlanningOrchestrator` now coordinates the SYNTAX result and CABG target report without deriving CABG-vs-PCI or graft instructions from the score.
- The orchestrator rejects CABG target records whose study ID, model ID, or immutable model revision differs from the SYNTAX inference envelope; a blocked CABG section does not erase an independently computed SYNTAX result.
- Model-derived SYNTAX results explicitly require specialist confirmation. Passing the machine completeness gate is not equivalent to clinical approval.
- A first adapter now calculates a score for the restricted simple-lesion subset, preserving `AUTOMATIC_MODEL` provenance in the result.
- The adapter blocks all currently enumerated advanced lesion modifiers when they are predicted present, instead of silently omitting their points.
- It blocks fractional stenosis percentages instead of rounding them across scoring boundaries.
- The existing manual specialist workflow remains available and keeps its original default provenance.

## Next engineering stages

1. Implement and validate model-specific post-processing that fills this envelope from vessel/lesion model outputs.
2. Complete the official SYNTAX I feature schema and conditional rules, then validate every branch against a locked set of official reference cases.
3. Connect and evaluate real image models for lesion, segment, stenosis, QCA, and modifier extraction; no synthetic fixture should be mistaken for image inference.
4. Connect the report UI and ZeroGPU teacher/Android offline student against the same versioned contract.


## CABG planning assistant — newly requested product scope

The product must also support patients with extensive/multivessel or diffuse coronary disease in whom the Heart Team considers CABG. The requested surgeon-facing feature is a proposed bypass-target map, not merely a generic "CABG may be considered" flag.

### Non-negotiable clinical distinction

- The number of stenoses alone (including more than three or four) is not a PCI-infeasibility rule and is not a standalone CABG indication.
- SYNTAX I is an anatomic complexity score. It does not identify the exact distal anastomosis site, prove that a distal vessel is graftable, select a conduit, or prescribe a surgical plan.
- The application must not turn a SYNTAX score threshold into an automatic CABG order. It may provide a guideline-grounded Heart Team discussion summary, while displaying relevant anatomy, clinical context, uncertainty, and rationale.
- A bypass target is a surgical planning candidate only. Final target and conduit decisions remain the responsibility of the cardiac surgeon and Heart Team; the app must never label its generated plan as an operative instruction.

### Required inputs before generating candidate targets

For each coronary branch/segment, the machine pipeline must retain:
- Coronary tree identity, segment, dominance, lesion start/end, proximal/distal relation, and source-view provenance.
- Distal landing-zone vessel diameter, visible length, disease burden, calcification, tortuosity, and confidence.
- Distal runoff / opacification quality, distal vessel continuity, and whether the target territory is supplied by a usable branch.
- Myocardial territory at risk and viability/ischemia data when available; distinguish unavailable from negative.
- Existing stents, prior grafts, competitive native flow risk, collateral filling, and CTO distal-cap / distal-bed visibility where assessable.
- Image acquisition limitations and whether multiple projections adequately show the candidate landing zone.
- Clinical/surgical context supplied from the record: LVEF, diabetes, renal function, frailty, prior sternotomy, comorbidities, surgical risk, and patient preference where available.
- Conduit assessment as a separate input: LIMA/RIMA availability, radial artery suitability and prior radial access, saphenous vein availability/quality, and aortic disease. Do not infer conduit suitability from coronary angiography.

### Proposed surgeon-facing output

For each candidate target, generate a structured record:
- targetVessel and coronarySegment
- candidateDistalLandingZone with image coordinates / frame references and anatomical landmarks
- estimatedDistalDiameterMm and visibleLandingZoneLengthMm
- distalDiseaseBurden, calcificationAtLandingZone, and runoffAssessment
- myocardialTerritory and ischemiaOrViabilityEvidence
- competitiveFlowConcern and collateralOrCTODistalBedNotes
- imageAdequacy, modelConfidence, and blockingReasons
- candidateConduitOptions only when independently assessed; otherwise NOT_ASSESSED
- rationale with traceable image and clinical evidence

The report should group targets by LAD, circumflex/obtuse marginal branches, RCA/PDA/PL branches and other anatomically present branches; show a coronary diagram with candidate landing zones; distinguish candidate, insufficient_evidence, and not_recommended_by_model rather than producing a forced graft count. Sequential grafting, composite grafting, proximal inflow/anastomosis configuration, and exact conduit assignment must not be prescribed by the image model.

### Safety and validation gates

- Do not emit a target candidate when distal vessel continuity, diameter, runoff, or landing-zone visibility is inadequate or uncertain; state exactly which evidence is missing.
- Do not treat an angiographic stenosis count or SYNTAX I/II value as proof of PCI infeasibility or as a direct graft-target map.
- Separate anatomical image inference from clinical risk assessment and conduit selection.
- Any CABG-vs-PCI discussion must be based on current guideline logic and patient-level context, with explicit Heart Team framing. The 2021 ACC/AHA/SCAI guideline notes that SYNTAX may help assess multivessel CAD complexity but has interobserver variability and lacks clinical variables; the 2024 ESC chronic coronary syndrome guideline likewise describes SYNTAX as an anatomic tool with limitations.
- Validate target-candidate detection against surgeon-labelled, multi-projection angiograms and operative reports, including cases with diffuse disease, CTO, small distal vessels, prior PCI/CABG, and poor runoff. Report sensitivity, precision, calibration, and case-level failure modes separately for target detection and landing-zone localization.
- No patient-care deployment until prospective external validation, clinical governance, privacy review, and applicable medical-device regulatory work are completed.

### Implementation sequence

1. Build a coronary target-candidate data contract and anatomical map independent of SYNTAX scoring.
2. Add image-based distal-vessel / landing-zone segmentation and confidence estimation.
3. Add target suitability evidence extraction (diameter, continuity, disease, calcification, runoff) with fail-closed handling.
4. Add surgeon-facing target map and evidence-linked report; do not assign grafts/conduits automatically.
5. Add optional clinical-context and conduit-assessment modules as separate validated components.
6. Validate with cardiac surgeons and labelled operative datasets before considering any clinical use.

## Safety and interpretation

A passing readiness gate means only that the machine prediction envelope is complete and above configured confidence thresholds. It is not proof that the predictions are correct, a clinical validation result, or authorization for patient-care decisions. Low-confidence cases remain blocked rather than receiving a fabricated score. Training data eligibility remains a separate, opt-in, consented and governed process.
