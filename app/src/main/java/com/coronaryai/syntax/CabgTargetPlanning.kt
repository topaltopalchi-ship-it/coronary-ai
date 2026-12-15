package com.coronaryai.syntax

/**
 * Research-only CABG distal-target screening contract.
 *
 * This module does not choose CABG vs PCI, prescribe graft count/conduits,
 * or issue operative instructions. A CANDIDATE is only a target for review
 * by the cardiac surgeon/Heart Team.
 */
enum class CabgTargetVessel { LAD, DIAGONAL, LCX, OM, RAMUS, RCA, PDA, PL, OTHER }
enum class CabgEvidenceState { PRESENT, ABSENT, UNCERTAIN }
enum class CabgRunoffAssessment { ADEQUATE, POOR, UNCERTAIN }
enum class CabgTargetStatus { CANDIDATE, INSUFFICIENT_EVIDENCE, NOT_RECOMMENDED_BY_MODEL }

data class CabgImageCoordinate(
    val imageId: String,
    val imageSha256: String,
    val projection: String,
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
    val vessel: CabgTargetVessel,
    val segmentCode: String,
    val distalDiameterMm: Double?,
    val landingZoneLengthMm: Double?,
    val distalDisease: CabgEvidenceState,
    val calcificationAtLandingZone: CabgEvidenceState,
    val runoff: CabgRunoffAssessment,
    val distalContinuityConfirmed: CabgEvidenceState,
    val imageAdequacy: CabgEvidenceState,
    val confidence: Double,
    val imageCoordinates: List<CabgImageCoordinate>,
    val modelId: String,
    val modelRevision: String,
    val sourceStudyId: String
) {
    init {
        require(candidateId.isNotBlank())
        require(segmentCode.matches(Regex("[0-9]{1,2}[a-z]?")))
        require(distalDiameterMm == null || (distalDiameterMm.isFinite() && distalDiameterMm > 0.0))
        require(landingZoneLengthMm == null || (landingZoneLengthMm.isFinite() && landingZoneLengthMm > 0.0))
        require(confidence.isFinite() && confidence in 0.0..1.0)
        require(modelId.isNotBlank() && sourceStudyId.isNotBlank())
        require(modelRevision.matches(Regex("(?:[a-fA-F0-9]{40}|sha256:[a-fA-F0-9]{64})"))) {
            "CABG model revision must be an immutable commit SHA or SHA-256 artifact digest"
        }
    }
}

data class CabgTargetAssessment(
    val candidateId: String,
    val status: CabgTargetStatus,
    val reasons: List<String>,
    val confidence: Double,
    val vessel: CabgTargetVessel,
    val segmentCode: String,
    val distalDiameterMm: Double?,
    val landingZoneLengthMm: Double?,
    val imageCoordinates: List<CabgImageCoordinate>,
    val modelId: String,
    val modelRevision: String,
    val sourceStudyId: String
)

object CabgTargetReadinessGate {
    const val DEFAULT_MIN_CONFIDENCE = 0.85

    fun evaluate(
        candidate: CabgTargetCandidate,
        minimumConfidence: Double = DEFAULT_MIN_CONFIDENCE
    ): CabgTargetAssessment {
        require(minimumConfidence.isFinite() && minimumConfidence in 0.0..1.0)
        val blockers = mutableListOf<String>()

        if (candidate.distalDiameterMm == null) blockers += "DISTAL_DIAMETER_MISSING"
        if (candidate.landingZoneLengthMm == null) blockers += "LANDING_ZONE_LENGTH_MISSING"
        if (candidate.imageCoordinates.isEmpty()) blockers += "IMAGE_COORDINATES_MISSING"
        if (candidate.distalDisease == CabgEvidenceState.UNCERTAIN) blockers += "DISTAL_DISEASE_UNCERTAIN"
        if (candidate.calcificationAtLandingZone == CabgEvidenceState.UNCERTAIN) blockers += "LANDING_ZONE_CALCIFICATION_UNCERTAIN"
        if (candidate.distalContinuityConfirmed != CabgEvidenceState.PRESENT) blockers += "DISTAL_CONTINUITY_NOT_CONFIRMED"
        if (candidate.imageAdequacy != CabgEvidenceState.PRESENT) blockers += "IMAGE_ADEQUACY_NOT_CONFIRMED"
        if (candidate.runoff == CabgRunoffAssessment.UNCERTAIN) blockers += "DISTAL_RUNOFF_UNCERTAIN"
        if (candidate.confidence < minimumConfidence) blockers += "LOW_MODEL_CONFIDENCE"

        val adverse = mutableListOf<String>()
        if (candidate.distalDisease == CabgEvidenceState.PRESENT) adverse += "DISEASE_AT_PROPOSED_LANDING_ZONE"
        if (candidate.calcificationAtLandingZone == CabgEvidenceState.PRESENT) adverse += "CALCIFICATION_AT_PROPOSED_LANDING_ZONE"
        if (candidate.runoff == CabgRunoffAssessment.POOR) adverse += "POOR_DISTAL_RUNOFF"

        val status = when {
            adverse.isNotEmpty() -> CabgTargetStatus.NOT_RECOMMENDED_BY_MODEL
            blockers.isNotEmpty() -> CabgTargetStatus.INSUFFICIENT_EVIDENCE
            else -> CabgTargetStatus.CANDIDATE
        }
        val reasons = when (status) {
            CabgTargetStatus.CANDIDATE -> listOf("EVIDENCE_COMPLETE_FOR_SURGEON_REVIEW_ONLY")
            CabgTargetStatus.INSUFFICIENT_EVIDENCE -> blockers
            CabgTargetStatus.NOT_RECOMMENDED_BY_MODEL -> adverse + blockers
        }

        return CabgTargetAssessment(
            candidateId = candidate.candidateId,
            status = status,
            reasons = reasons,
            confidence = candidate.confidence,
            vessel = candidate.vessel,
            segmentCode = candidate.segmentCode,
            distalDiameterMm = candidate.distalDiameterMm,
            landingZoneLengthMm = candidate.landingZoneLengthMm,
            imageCoordinates = candidate.imageCoordinates,
            modelId = candidate.modelId,
            modelRevision = candidate.modelRevision,
            sourceStudyId = candidate.sourceStudyId
        )
    }
}


/** Batch report for one study and one immutable model build. */
data class CabgTargetPlanningReport(
    val sourceStudyId: String,
    val modelId: String,
    val modelRevision: String,
    val assessments: List<CabgTargetAssessment>
) {
    val candidateCount: Int get() = assessments.count { it.status == CabgTargetStatus.CANDIDATE }
    val insufficientEvidenceCount: Int get() = assessments.count {
        it.status == CabgTargetStatus.INSUFFICIENT_EVIDENCE
    }
    val notRecommendedCount: Int get() = assessments.count {
        it.status == CabgTargetStatus.NOT_RECOMMENDED_BY_MODEL
    }
}

/**
 * Evaluates all detected distal targets without ranking or assigning grafts.
 * Inputs must belong to the same study and exact model revision so evidence
 * from unrelated studies/builds cannot be silently mixed in one report.
 */
object CabgTargetPlanningEngine {
    fun evaluateStudy(
        candidates: List<CabgTargetCandidate>,
        minimumConfidence: Double = CabgTargetReadinessGate.DEFAULT_MIN_CONFIDENCE
    ): CabgTargetPlanningReport {
        require(candidates.isNotEmpty()) { "CABG_TARGET_CANDIDATES_EMPTY" }
        require(candidates.map { it.candidateId }.distinct().size == candidates.size) {
            "CABG_TARGET_DUPLICATE_CANDIDATE_IDS"
        }
        val studyIds = candidates.map { it.sourceStudyId }.distinct()
        require(studyIds.size == 1) { "CABG_TARGET_MIXED_SOURCE_STUDIES" }
        val modelIds = candidates.map { it.modelId }.distinct()
        require(modelIds.size == 1) { "CABG_TARGET_MIXED_MODELS" }
        val revisions = candidates.map { it.modelRevision }.distinct()
        require(revisions.size == 1) { "CABG_TARGET_MIXED_MODEL_REVISIONS" }

        return CabgTargetPlanningReport(
            sourceStudyId = studyIds.single(),
            modelId = modelIds.single(),
            modelRevision = revisions.single(),
            assessments = candidates.map {
                CabgTargetReadinessGate.evaluate(it, minimumConfidence)
            }
        )
    }
}
