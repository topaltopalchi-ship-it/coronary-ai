package com.coronaryai.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DecisionSupportReadinessTest {
    @Test fun incompleteContextIsNotReadyForEvidenceReview() {
        val result = DecisionSupportReadiness.assess(DecisionSupportContext())
        assertFalse(result.readyForEvidenceReview)
        assertTrue(result.missingItems.contains("Renal function"))
    }

    @Test fun suspectedScadCreatesExplicitReviewFlagNotTreatmentInstruction() {
        val result = DecisionSupportReadiness.assess(
            DecisionSupportContext(suspectedScad = true)
        )
        assertTrue(result.safetyFlagsForClinicianReview.any { it.contains("SCAD") })
    }

    @Test fun completeContextPassesReadinessGate() {
        val result = DecisionSupportReadiness.assess(
            DecisionSupportContext(
                presentation = "ACS",
                kidneyFunctionKnown = true,
                ejectionFractionKnown = true,
                hemodynamicStatusKnown = true,
                coronaryAnatomyReviewed = true
            )
        )
        assertTrue(result.readyForEvidenceReview)
        assertEquals(0, result.missingItems.size)
    }
}
