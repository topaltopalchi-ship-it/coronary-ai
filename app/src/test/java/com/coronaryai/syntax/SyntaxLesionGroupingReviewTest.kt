package com.coronaryai.syntax

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class SyntaxLesionGroupingReviewTest {
    @Test
    fun lessThanThreeReferenceDiametersSuggestsSameLesionButNeedsSpecialistDecision() {
        val review = SyntaxLesionSeparationReview("L1", "L2", 2.99)
        assertEquals(SyntaxLesionGroupingDecision.SAME_LESION, review.recommendedDecision)
        assertEquals(SyntaxLesionGroupingStatus.AWAITING_SPECIALIST_DECISION, review.status)
        assertFalse(SyntaxLesionGroupingReviewer.allReviewedAndConfirmed(listOf(review)))
    }

    @Test
    fun moreThanThreeReferenceDiametersSuggestsSeparateLesions() {
        val review = SyntaxLesionSeparationReview(
            "L1", "L2", 3.01,
            specialistDecision = SyntaxLesionGroupingDecision.SEPARATE_LESIONS
        )
        assertEquals(SyntaxLesionGroupingDecision.SEPARATE_LESIONS, review.recommendedDecision)
        assertEquals(SyntaxLesionGroupingStatus.SPECIALIST_CONFIRMED_RULE, review.status)
        assertTrue(SyntaxLesionGroupingReviewer.allReviewedAndConfirmed(listOf(review)))
    }

    @Test
    fun exactlyThreeReferenceDiametersRequiresExplicitSpecialistDecision() {
        val pending = SyntaxLesionSeparationReview("L1", "L2", 3.0)
        assertEquals(null, pending.recommendedDecision)
        assertEquals(SyntaxLesionGroupingStatus.AWAITING_SPECIALIST_DECISION, pending.status)

        val decided = pending.copy(specialistDecision = SyntaxLesionGroupingDecision.SEPARATE_LESIONS)
        assertEquals(SyntaxLesionGroupingStatus.SPECIALIST_CONFIRMED_BOUNDARY_CASE, decided.status)
        assertTrue(SyntaxLesionGroupingReviewer.allReviewedAndConfirmed(listOf(decided)))
    }

    @Test
    fun overridingDistanceRecommendationRequiresReason() {
        assertThrows(IllegalArgumentException::class.java) {
            SyntaxLesionSeparationReview(
                "L1", "L2", 2.0,
                specialistDecision = SyntaxLesionGroupingDecision.SEPARATE_LESIONS
            )
        }
        val override = SyntaxLesionSeparationReview(
            "L1", "L2", 2.0,
            specialistDecision = SyntaxLesionGroupingDecision.SEPARATE_LESIONS,
            overrideReason = "Specialist documented anatomical separation"
        )
        assertEquals(SyntaxLesionGroupingStatus.SPECIALIST_OVERRIDE_REQUIRES_REASON, override.status)
        assertTrue(SyntaxLesionGroupingReviewer.allReviewedAndConfirmed(listOf(override)))
    }

    @Test
    fun rejectsUnknownAndDuplicateUnorderedPairs() {
        val one = SyntaxLesionSeparationReview("L1", "L2", 2.0)
        assertThrows(IllegalArgumentException::class.java) {
            SyntaxLesionGroupingReviewer.validateReviews(setOf("L1", "L2"), listOf(one, one.copy(
                firstLesionId = "L2", secondLesionId = "L1"
            )))
        }
        assertThrows(IllegalArgumentException::class.java) {
            SyntaxLesionGroupingReviewer.validateReviews(setOf("L1"), listOf(one))
        }
    }

    @Test
    fun rejectsInvalidDistanceAndSelfComparison() {
        assertThrows(IllegalArgumentException::class.java) {
            SyntaxLesionSeparationReview("L1", "L2", Double.NaN)
        }
        assertThrows(IllegalArgumentException::class.java) {
            SyntaxLesionSeparationReview("L1", "L1", 1.0)
        }
    }
}
