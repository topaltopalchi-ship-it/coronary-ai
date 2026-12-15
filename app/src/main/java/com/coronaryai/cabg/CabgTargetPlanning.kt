package com.coronaryai.cabg

/**
 * Research-stage, image-evidence contract for CABG distal-target candidates.
 *
 * This module does not select conduits, prescribe an operation, or convert a
 * SYNTAX score into graft instructions. A candidate is only a traceable
 * planning observation requiring independent clinical validation.
 */
enum class CabgTargetStatus {
    CANDIDATE,
    INSUFFICIENT_EVIDENCE,
    NOT_RECOMMENDED_BY_MODEL
}

enum class CabgCoronaryTerritory {
    LAD, DIAGONAL, LCX, OM, RAMUS, RCA, PDA, PL, OTHER
}

enum class CabgEvidenceState { PRESENT, ABSENT, UNCERTAIN }
enum class CabgRunoff { GOOD, MODERATE, POOR, NOT_ASSESSABLE }
enum class CabgImageAdequacy { ADEQUATE, INADEQUATE, NOT_ASSESSABLE }

data class CabgImagePoint(
    val imageId: String,
    val imageSha256: String,
    val projection: String,
    /** Normalized coordinates in [0,1], relative to the original image. */
    val x: Double,
    val y: Double
) {
    init {
        require(imageId.isNotBlank())
        require(imageSha256.matches(Regex("[a-fA-F0-9]{64}")))
        require(projection.isNotBlank())
        require(x.isFinite() && x in 0.0..1.0)
        require(y.isFinite() && y in 0.0..1.0)
    }
}

data class CabgTargetCandidate(
    val candidateId: String,
    val territory: CabgCoronaryTerritory,
    val targetSegmentCode: String,
    val imageEvidence: List<CabgImagePoint>,
    val distalLandingZoneStart: CabgImagePoint?,
    val distalLandingZoneEnd: CabgImagePoint?,
    val distalVesselDiameterMm: Double?,
    val visibleLandingZoneLengthMm: Double?,
    val distalDisease: CabgEvidenceState,
    val distalCalcification: CabgEvidenceState,
    val runoff: CabgRunoff,
    val imageAdequacy: CabgImageAdequacy,
    val myocardialTerritoryEvidence: CabgEvidenceState,
    val ischemiaOrViabilityEvidence: CabgEvidenceState,
    val competitiveFlowRisk: CabgEvidenceState,
    val distalBedBeyondCtoVisible: CabgEvidenceState,
    val confidence: Double,
    val modelId: String,
    val modelRevision: String,
    val sourceStudyId: String
) {
    init {
        require(candidateId.isNotBlank())
        require(targetSegmentCode.matches(Regex("[0-9]{1,2}[a-z]?")))
        require(confidence.isFinite() && confidence in 0.0..1.0)
        require(modelId.isNotBlank() && sourceStudyId.isNotBlank())
        require(modelRevision.matches(Regex("(?:[a-fA-F0-9]{40}|sha256:[a-fA-F0-9]{64})")))
        require(distalVesselDiameterMm == null || distalVesselDiameterMm.isFinite())
        require(visibleLandingZoneLengthMm == null || visibleLandingZoneLengthMm.isFinite())
    }
}

data class CabgTargetAssessment(
    val candidate: CabgTargetCandidate,
    val status: CabgTargetStatus,
    val blockers: List<String>,
    val rationale: List<String>
)

/**
 * Conservative completeness gate. It deliberately does not infer conduit
 * suitability, graft count, graft configuration, or CABG-vs-PCI indication.
 */
object CabgTargetReadinessGate {
    const val DEFAULT_MIN_CONFIDENCE = 0.85
    const val MIN_DISTAL_DIAMETER_MM = 1.5
    const val MIN_VISIBLE_LANDING_ZONE_MM = 5.0

    fun assess(
        candidate: CabgTargetCandidate,
        minimumConfidence: Double = DEFAULT_MIN_CONFIDENCE
    ): CabgTargetAssessment {
        require(minimumConfidence.isFinite() && minimumConfidence in 0.0..1.0)
        val blockers = mutableListOf<String>()
        val rationale = mutableListOf<String>()

        if (candidate.imageEvidence.isEmpty()) blockers += "IMAGE_EVIDENCE_MISSING"
        if (candidate.distalLandingZoneStart == null || candidate.distalLandingZoneEnd == null) {
            blockers += "LANDING_ZONE_COORDINATES_MISSING"
        }
        if (candidate.distalVesselDiameterMm == null ||
            candidate.distalVesselDiameterMm < MIN_DISTAL_DIAMETER_MM
        ) blockers += "DISTAL_DIAMETER_INSUFFICIENT_OR_UNKNOWN"
        if (candidate.visibleLandingZoneLengthMm == null ||
            candidate.visibleLandingZoneLengthMm < MIN_VISIBLE_LANDING_ZONE_MM
        ) blockers += "LANDING_ZONE_LENGTH_INSUFFICIENT_OR_UNKNOWN"
        if (candidate.imageAdequacy != CabgImageAdequacy.ADEQUATE) {
            blockers += "IMAGE_ADEQUACY_NOT_CONFIRMED"
        }
        if (candidate.runoff == CabgRunoff.NOT_ASSESSABLE) blockers += "DISTAL_RUNOFF_NOT_ASSESSABLE"
        if (candidate.runoff == CabgRunoff.POOR) blockers += "POOR_DISTAL_RUNOFF"
        if (candidate.distalDisease == CabgEvidenceState.UNCERTAIN) blockers += "DISTAL_DISEASE_UNCERTAIN"
        if (candidate.distalCalcification == CabgEvidenceState.UNCERTAIN) blockers += "DISTAL_CALCIFICATION_UNCERTAIN"
        if (candidate.myocardialTerritoryEvidence != CabgEvidenceState.PRESENT) {
            blockers += "MYOCARDIAL_TERRITORY_NOT_ESTABLISHED"
        }
        if (candidate.ischemiaOrViabilityEvidence == CabgEvidenceState.UNCERTAIN) {
            blockers += "ISCHEMIA_OR_VIABILITY_UNCERTAIN"
        }
        if (candidate.competitiveFlowRisk == CabgEvidenceState.UNCERTAIN) {
            blockers += "COMPETITIVE_FLOW_RISK_UNCERTAIN"
        }
        if (candidate.distalBedBeyondCtoVisible == CabgEvidenceState.UNCERTAIN) {
            blockers += "CTO_DISTAL_BED_VISIBILITY_UNCERTAIN"
        }
        if (candidate.confidence < minimumConfidence) blockers += "MODEL_CONFIDENCE_BELOW_THRESHOLD"

        if (candidate.distalDisease == CabgEvidenceState.PRESENT) {
            rationale += "DISTAL_DISEASE_PRESENT_REQUIRES_SURGICAL_REVIEW"
        }
        if (candidate.distalCalcification == CabgEvidenceState.PRESENT) {
            rationale += "DISTAL_CALCIFICATION_PRESENT_REQUIRES_SURGICAL_REVIEW"
        }
        if (candidate.competitiveFlowRisk == CabgEvidenceState.PRESENT) {
            blockers += "COMPETITIVE_FLOW_RISK_PRESENT"
        }
        if (candidate.distalBedBeyondCtoVisible == CabgEvidenceState.ABSENT) {
            blockers += "CTO_DISTAL_BED_NOT_VISIBLE"
        }
        if (candidate.ischemiaOrViabilityEvidence == CabgEvidenceState.ABSENT) {
            rationale += "NO_POSITIVE_ISCHEMIA_OR_VIABILITY_EVIDENCE_SUPPLIED"
        }

        val status = if (blockers.isNotEmpty()) {
            CabgTargetStatus.INSUFFICIENT_EVIDENCE
        } else {
            CabgTargetStatus.CANDIDATE
        }
        return CabgTargetAssessment(candidate, status, blockers.distinct(), rationale.distinct())
    }
}
