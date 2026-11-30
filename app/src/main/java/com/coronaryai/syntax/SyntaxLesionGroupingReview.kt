package com.coronaryai.syntax

enum class SyntaxLesionGroupingDecision { SAME_LESION, SEPARATE_LESIONS }

enum class SyntaxLesionGroupingStatus {
    AWAITING_SPECIALIST_DECISION,
    SPECIALIST_CONFIRMED_RULE,
    SPECIALIST_CONFIRMED_BOUNDARY_CASE,
    SPECIALIST_OVERRIDE_REQUIRES_REASON
}

/**
 * Audit record for a specialist's assessment of the distance between two candidate
 * stenoses. The three-reference-diameter rule is a prompt, never an automatic merge.
 */
data class SyntaxLesionSeparationReview(
    val firstLesionId: String,
    val secondLesionId: String,
    val distanceInReferenceDiameters: Double,
    val specialistDecision: SyntaxLesionGroupingDecision? = null,
    val overrideReason: String? = null
) {
    init {
        require(firstLesionId.isNotBlank() && secondLesionId.isNotBlank())
        require(firstLesionId != secondLesionId) { "A lesion cannot be compared with itself" }
        require(distanceInReferenceDiameters.isFinite() && distanceInReferenceDiameters >= 0.0) {
            "Lesion separation must be a finite, non-negative number of reference diameters"
        }
        require(overrideReason == null || overrideReason.isNotBlank())
        if (specialistDecision == null) {
            require(overrideReason == null) { "An override reason requires a specialist decision" }
        } else if (recommendedDecision != null && specialistDecision != recommendedDecision) {
            require(!overrideReason.isNullOrBlank()) {
                "A decision that overrides the distance rule requires a documented reason"
            }
        }
    }

    /** Exactly 3.0 diameters is intentionally unresolved by the published less/greater rule. */
    val recommendedDecision: SyntaxLesionGroupingDecision?
        get() = when {
            distanceInReferenceDiameters < 3.0 -> SyntaxLesionGroupingDecision.SAME_LESION
            distanceInReferenceDiameters > 3.0 -> SyntaxLesionGroupingDecision.SEPARATE_LESIONS
            else -> null
        }

    val status: SyntaxLesionGroupingStatus
        get() = when {
            specialistDecision == null -> SyntaxLesionGroupingStatus.AWAITING_SPECIALIST_DECISION
            recommendedDecision == null -> SyntaxLesionGroupingStatus.SPECIALIST_CONFIRMED_BOUNDARY_CASE
            specialistDecision == recommendedDecision -> SyntaxLesionGroupingStatus.SPECIALIST_CONFIRMED_RULE
            else -> SyntaxLesionGroupingStatus.SPECIALIST_OVERRIDE_REQUIRES_REASON
        }
}

/** Validates the audit trail without merging lesions or changing a SYNTAX score. */
object SyntaxLesionGroupingReviewer {
    fun validateReviews(
        lesionIds: Set<String>,
        reviews: List<SyntaxLesionSeparationReview>
    ) {
        require(lesionIds.isNotEmpty() && lesionIds.all { it.isNotBlank() })
        val seenPairs = mutableSetOf<Set<String>>()
        reviews.forEach { review ->
            require(review.firstLesionId in lesionIds && review.secondLesionId in lesionIds) {
                "A separation review references an unknown lesion"
            }
            require(seenPairs.add(setOf(review.firstLesionId, review.secondLesionId))) {
                "Each candidate lesion pair may be reviewed only once"
            }
        }
    }

    fun allReviewedAndConfirmed(reviews: List<SyntaxLesionSeparationReview>): Boolean =
        reviews.isNotEmpty() && reviews.all {
            it.specialistDecision != null &&
                (it.recommendedDecision == null ||
                    it.specialistDecision == it.recommendedDecision ||
                    !it.overrideReason.isNullOrBlank())
        }
}
