package com.coronaryai.imaging

/**
 * An observation emitted by a future validated coronary-anatomy model.
 * Candidate labels are evidence supplied by that model, not inferred here.
 */
data class LesionCandidateObservation(
    val observationId: String,
    val sourceId: String,
    val frameIndex: Long,
    val viewIdentifier: String,
    val vesselCandidate: String?,
    val segmentCandidate: String?,
    val confidence: Double,
    val geometryCalibration: GeometryCalibrationStatus,
    val qualityUsable: Boolean,
    val anatomyEvidenceValidated: Boolean
)

enum class GeometryCalibrationStatus {
    MISSING,
    UNVERIFIED,
    VERIFIED
}

enum class CrossViewAssociationStatus {
    UNRESOLVED,
    ELIGIBLE_FOR_SPECIALIST_REVIEW
}

enum class CrossViewAssociationReason {
    INSUFFICIENT_OBSERVATIONS,
    SAME_VIEW_ONLY,
    LOW_OR_INVALID_CONFIDENCE,
    UNUSABLE_IMAGE_QUALITY,
    UNVALIDATED_ANATOMY_EVIDENCE,
    MISSING_VESSEL_OR_SEGMENT,
    ANATOMY_DISAGREEMENT,
    GEOMETRY_NOT_VERIFIED,
    REVIEW_GATE_PASSED
}

data class CrossViewAssociationAssessment(
    val status: CrossViewAssociationStatus,
    val reason: CrossViewAssociationReason,
    val observationIds: List<String>,
    /** This module never authorizes automatic lesion merging. */
    val automaticMergeAllowed: Boolean = false,
    val researchOnly: Boolean = true
)

/**
 * Conservative pairwise gate for future multi-view lesion matching.
 *
 * Passing means only that the pair may be presented for specialist review. It does
 * not establish that observations represent the same physical lesion. No masks,
 * coordinates, stenosis values, or clinical scores are fused by this class.
 */
object CrossViewLesionAssociator {
    fun assess(
        first: LesionCandidateObservation,
        second: LesionCandidateObservation,
        minimumConfidence: Double = 0.85
    ): CrossViewAssociationAssessment {
        require(minimumConfidence in 0.0..1.0) { "minimumConfidence must be in [0,1]" }
        val ids = listOf(first.observationId, second.observationId)

        fun unresolved(reason: CrossViewAssociationReason) =
            CrossViewAssociationAssessment(
                CrossViewAssociationStatus.UNRESOLVED,
                reason,
                ids
            )

        if (first.observationId.isBlank() || second.observationId.isBlank() ||
            first.observationId == second.observationId ||
            first.sourceId.isBlank() || second.sourceId.isBlank()
        ) return unresolved(CrossViewAssociationReason.INSUFFICIENT_OBSERVATIONS)

        if (first.viewIdentifier.isBlank() || second.viewIdentifier.isBlank() ||
            first.viewIdentifier == second.viewIdentifier
        ) return unresolved(CrossViewAssociationReason.SAME_VIEW_ONLY)

        if (!first.confidence.isFinite() || !second.confidence.isFinite() ||
            first.confidence !in minimumConfidence..1.0 ||
            second.confidence !in minimumConfidence..1.0
        ) return unresolved(CrossViewAssociationReason.LOW_OR_INVALID_CONFIDENCE)

        if (!first.qualityUsable || !second.qualityUsable) {
            return unresolved(CrossViewAssociationReason.UNUSABLE_IMAGE_QUALITY)
        }
        if (!first.anatomyEvidenceValidated || !second.anatomyEvidenceValidated) {
            return unresolved(CrossViewAssociationReason.UNVALIDATED_ANATOMY_EVIDENCE)
        }

        val firstVessel = first.vesselCandidate?.takeIf { it.isNotBlank() }
        val secondVessel = second.vesselCandidate?.takeIf { it.isNotBlank() }
        val firstSegment = first.segmentCandidate?.takeIf { it.isNotBlank() }
        val secondSegment = second.segmentCandidate?.takeIf { it.isNotBlank() }
        if (firstVessel == null || secondVessel == null ||
            firstSegment == null || secondSegment == null
        ) return unresolved(CrossViewAssociationReason.MISSING_VESSEL_OR_SEGMENT)

        if (!firstVessel.equals(secondVessel, ignoreCase = true) ||
            !firstSegment.equals(secondSegment, ignoreCase = true)
        ) return unresolved(CrossViewAssociationReason.ANATOMY_DISAGREEMENT)

        if (first.geometryCalibration != GeometryCalibrationStatus.VERIFIED ||
            second.geometryCalibration != GeometryCalibrationStatus.VERIFIED
        ) return unresolved(CrossViewAssociationReason.GEOMETRY_NOT_VERIFIED)

        return CrossViewAssociationAssessment(
            status = CrossViewAssociationStatus.ELIGIBLE_FOR_SPECIALIST_REVIEW,
            reason = CrossViewAssociationReason.REVIEW_GATE_PASSED,
            observationIds = ids
        )
    }
}
