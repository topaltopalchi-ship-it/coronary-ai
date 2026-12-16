package com.coronaryai.imaging

/**
 * Research-only case container for images acquired in different angiographic projections.
 *
 * It records acquisition metadata and expert-reviewed labels; it does not register images,
 * infer vessel identity, calculate stenosis, or provide clinical recommendations.
 */
enum class CoronaryProjectionPlane { RAO, LAO, AP, PA, UNKNOWN }
enum class CoronaryProjectionTilt { CRANIAL, CAUDAL, NEUTRAL, UNKNOWN }
enum class AnatomyReviewStatus { UNREVIEWED, EXPERT_CONFIRMED, EXPERT_REJECTED }

data class CoronaryViewMetadata(
    val imageId: String,
    val caseId: String,
    val injectionSessionId: String,
    val projectionPlane: CoronaryProjectionPlane,
    val projectionTilt: CoronaryProjectionTilt,
    val primaryAngleDegrees: Double? = null,
    val secondaryAngleDegrees: Double? = null,
    val sourceDescription: String = "unknown"
) {
    init {
        require(imageId.isNotBlank()) { "Image ID is required" }
        require(caseId.isNotBlank()) { "Pseudonymous case ID is required" }
        require(injectionSessionId.isNotBlank()) { "Injection session ID is required" }
        require(primaryAngleDegrees == null || primaryAngleDegrees.isFinite())
        require(secondaryAngleDegrees == null || secondaryAngleDegrees.isFinite())
    }
}

data class CoronaryMultiViewImageAnnotation(
    val imageId: String,
    val structureLabel: String,
    val reviewStatus: AnatomyReviewStatus,
    val reviewerId: String? = null,
    val note: String? = null
) {
    init {
        require(imageId.isNotBlank())
        require(structureLabel.isNotBlank())
        require(
            reviewStatus != AnatomyReviewStatus.EXPERT_CONFIRMED ||
                !reviewerId.isNullOrBlank()
        ) { "Expert-confirmed labels require a reviewer identifier" }
    }
}

sealed class MultiViewCaseValidation {
    data class Accepted(val distinctProjectionCount: Int) : MultiViewCaseValidation()
    data class Rejected(val reason: String) : MultiViewCaseValidation()
}

data class CoronaryMultiViewResearchCase(
    val caseId: String,
    val injectionSessionId: String,
    val views: List<CoronaryViewMetadata>,
    val annotations: List<CoronaryMultiViewImageAnnotation> = emptyList()
) {
    val researchOnly: Boolean = true
    val clinicalUseAllowed: Boolean = false

    fun validateForMultiViewComparison(): MultiViewCaseValidation {
        if (caseId.isBlank() || injectionSessionId.isBlank()) {
            return MultiViewCaseValidation.Rejected("Case and injection-session identifiers are required")
        }
        if (views.size < 2) {
            return MultiViewCaseValidation.Rejected("At least two views are required")
        }
        if (views.any { it.caseId != caseId || it.injectionSessionId != injectionSessionId }) {
            return MultiViewCaseValidation.Rejected(
                "All views must belong to the same pseudonymous case and injection session"
            )
        }
        if (views.map { it.imageId }.distinct().size != views.size) {
            return MultiViewCaseValidation.Rejected("Image identifiers must be unique")
        }
        val projections = views.map { it.projectionPlane to it.projectionTilt }.distinct()
        if (projections.size < 2) {
            return MultiViewCaseValidation.Rejected("Views must have distinct recorded projections")
        }
        if (annotations.any { annotation -> views.none { it.imageId == annotation.imageId } }) {
            return MultiViewCaseValidation.Rejected("Every annotation must reference an image in this case")
        }
        return MultiViewCaseValidation.Accepted(projections.size)
    }

    companion object {
        fun from(
            views: List<CoronaryViewMetadata>,
            annotations: List<CoronaryMultiViewImageAnnotation> = emptyList()
        ): CoronaryMultiViewResearchCase {
            require(views.isNotEmpty()) { "At least one view is required" }
            val first = views.first()
            return CoronaryMultiViewResearchCase(
                caseId = first.caseId,
                injectionSessionId = first.injectionSessionId,
                views = views.toList(),
                annotations = annotations.toList()
            )
        }
    }
}
