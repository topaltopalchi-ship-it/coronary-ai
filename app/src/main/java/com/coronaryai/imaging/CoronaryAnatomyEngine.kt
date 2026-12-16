package com.coronaryai.imaging

/**
 * Research-only workspace for organizing coronary angiography projections.
 *
 * It stores acquisition metadata and expert-confirmed annotations. It does not
 * infer anatomy from pixels, register images, or assert that branches in different
 * projections are the same vessel. Cross-view correspondence must be confirmed
 * by a qualified reviewer.
 */
enum class CoronaryProjection {
    RAO_CAUDAL,
    RAO_CRANIAL,
    LAO_CAUDAL,
    LAO_CRANIAL,
    AP_CAUDAL,
    AP_CRANIAL,
    UNKNOWN
}

enum class CoronaryImageSource {
    SCREEN_PHOTO,
    EXPORTED_IMAGE,
    DICOM,
    CINE_FRAME
}

enum class CoronaryImageQuality {
    ACCEPTABLE_FOR_RESEARCH_REVIEW,
    LIMITED,
    UNUSABLE,
    NOT_REVIEWED
}

enum class CoronaryAnatomyStructure {
    LEFT_MAIN,
    LAD,
    LCX,
    DIAGONAL,
    OBTUSE_MARGINAL,
    RAMUS_INTERMEDIUS,
    OTHER,
    UNCERTAIN
}

enum class AnnotationReviewState {
    UNREVIEWED,
    EXPERT_CONFIRMED,
    NEEDS_SECOND_REVIEW,
    REJECTED
}

data class CoronaryViewRecord(
    val caseId: String,
    val viewId: String,
    val projection: CoronaryProjection,
    val primaryAngleDegrees: Double?,
    val secondaryAngleDegrees: Double?,
    val source: CoronaryImageSource,
    val quality: CoronaryImageQuality = CoronaryImageQuality.NOT_REVIEWED
)

data class CoronaryAnatomyAnnotation(
    val viewId: String,
    val structure: CoronaryAnatomyStructure,
    val reviewerId: String,
    val reviewState: AnnotationReviewState,
    /** Optional free-text note; do not put patient identifiers here. */
    val note: String? = null
)

sealed class CoronaryAnatomyWorkspaceResult {
    data class Ready(
        val caseId: String,
        val views: List<CoronaryViewRecord>,
        val annotations: List<CoronaryAnatomyAnnotation>,
        val status: String
    ) : CoronaryAnatomyWorkspaceResult()

    data class Rejected(val reason: String) : CoronaryAnatomyWorkspaceResult()
}

object CoronaryAnatomyEngine {
    /**
     * Validates and groups views for a research review. No automated anatomical
     * classification or cross-view vessel matching is performed.
     */
    fun prepare(
        views: List<CoronaryViewRecord>,
        annotations: List<CoronaryAnatomyAnnotation> = emptyList()
    ): CoronaryAnatomyWorkspaceResult {
        if (views.isEmpty()) {
            return CoronaryAnatomyWorkspaceResult.Rejected("At least one angiographic view is required.")
        }
        val caseIds = views.map { it.caseId.trim() }.toSet()
        if (caseIds.size != 1 || caseIds.any { it.isBlank() }) {
            return CoronaryAnatomyWorkspaceResult.Rejected(
                "All views must belong to one non-empty research case ID."
            )
        }
        if (views.any { it.viewId.isBlank() }) {
            return CoronaryAnatomyWorkspaceResult.Rejected("Every view must have a non-empty view ID.")
        }
        if (views.map { it.viewId }.distinct().size != views.size) {
            return CoronaryAnatomyWorkspaceResult.Rejected("View IDs must be unique within a case.")
        }
        if (views.any {
                listOfNotNull(it.primaryAngleDegrees, it.secondaryAngleDegrees).any { angle ->
                    !angle.isFinite() || angle !in -180.0..180.0
                }
            }) {
            return CoronaryAnatomyWorkspaceResult.Rejected(
                "Projection angles must be finite values between -180 and 180 degrees."
            )
        }
        val viewIds = views.map { it.viewId }.toSet()
        if (annotations.any { it.viewId !in viewIds }) {
            return CoronaryAnatomyWorkspaceResult.Rejected(
                "Every annotation must reference a view included in this case."
            )
        }
        if (annotations.any {
                it.reviewState == AnnotationReviewState.EXPERT_CONFIRMED && it.reviewerId.isBlank()
            }) {
            return CoronaryAnatomyWorkspaceResult.Rejected(
                "Expert-confirmed annotations require a reviewer identifier."
            )
        }

        val confirmedCount = annotations.count {
            it.reviewState == AnnotationReviewState.EXPERT_CONFIRMED
        }
        val status = when {
            views.size < 2 -> "Single-view research review only; a second projection is not available."
            confirmedCount == 0 ->
                "Multi-view set prepared; anatomical labels and cross-view correspondence still require expert review."
            else ->
                "Multi-view set prepared with $confirmedCount expert-confirmed annotation(s); cross-view correspondence is not inferred."
        }
        return CoronaryAnatomyWorkspaceResult.Ready(
            caseId = caseIds.first(),
            views = views.toList(),
            annotations = annotations.toList(),
            status = status
        )
    }
}
