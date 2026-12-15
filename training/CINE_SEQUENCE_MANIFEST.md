## Cine sequence manifest validation (research-only)

This local-only utility validates one JSONL row per selected Cine frame. It preserves sequence, case, patient, source, projection, frame index, timestamp, cardiac phase, and frame-hash provenance.

Checks include exact schema, de-identification/governance markers, SHA-256 syntax (and optionally local source/frame hashes), positive image dimensions, stable source and projection within a sequence, unique frame indices, strictly increasing timestamps in frame-index order, and patient-level split isolation.

Temporal dataset gates:
- Every Cine sequence must contain at least two frames.
- Perforation research sequences require an expert-marked frame with extravascular-contrast evidence.
- Myocardial-bridge research sequences require both systolic and diastolic phase annotations, plus expert-marked compression and release evidence.
- Dissection sequences may use Cine; still-image annotation remains a separate pathway.

These are dataset eligibility checks, not diagnostic criteria. The validator does not infer cardiac phase, detect contrast leakage, classify complications, convert frame observations into a diagnosis, or recommend treatment. Unknown cardiac phase remains unknown and missing required evidence fails closed.

Example:
python -m training.validate_cine_sequence_manifest --manifest /secure/data/cine_sequences.jsonl --report /secure/reports/cine_validation.json --asset-root /secure/data --verify-hashes

Keep source DICOM, frames, manifests, and reports in the approved secure local environment. Never commit patient data or generated manifests. Research-only; clinical validity is not established.
