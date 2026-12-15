package com.coronaryai.syntax

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutomaticSyntaxScoringAdapterTest {
    private fun inference(
        modifierOverrides: Map<String, AutomaticFeatureEvidence> = emptyMap()
    ): AutomaticSyntaxInference {
        val modifiers = AutomaticSyntaxLesion.REQUIRED_MODIFIERS.associateWith {
            AutomaticFeatureEvidence(AutomaticFeatureEvidence.State.ABSENT, 0.99)
        } + modifierOverrides
        return AutomaticSyntaxInference(
            modelId = "coronary-syntax-research",
            modelRevision = "sha256:" + "c".repeat(64),
            sourceImageSha256 = "d".repeat(64),
            dominance = AutomaticPrediction(SyntaxCoronaryDominance.RIGHT, 0.99),
            leftCoronarySystemCovered = AutomaticPrediction(true, 0.99),
            rightCoronarySystemCovered = AutomaticPrediction(true, 0.99),
            lesionGroupingResolved = AutomaticPrediction(true, 0.99),
            lesions = listOf(
                AutomaticSyntaxLesion(
                    lesionId = "AUTO-1",
                    segmentCodes = setOf("6"),
                    stenosisPercent = AutomaticNumericPrediction(75.0, 0.99),
                    referenceVesselDiameterMm = AutomaticNumericPrediction(2.8, 0.99),
                    lesionLengthMm = AutomaticNumericPrediction(14.0, 0.99),
                    modifiers = modifiers
                )
            ),
            diffuseSmallVesselAssessmentComplete = AutomaticPrediction(true, 0.99),
            diffuseSmallVesselSegments = emptyList()
        )
    }

    @Test
    fun calculatesSimpleAutomaticSyntaxScoreWithoutSpecialistApproval() {
        val result = AutomaticSyntaxScoringAdapter.calculate(inference())
        assertTrue(result is AutomaticSyntaxScoringResult.Scored)
        val scored = (result as AutomaticSyntaxScoringResult.Scored).score
        assertEquals(7.0, scored.totalScore, 0.000001)
        assertFalse(scored.requiresSpecialistConfirmation)
        assertEquals(SyntaxAssessmentSource.AUTOMATIC_MODEL, scored.assessmentSource)
    }

    @Test
    fun advancedModifierDoesNotGetSilentlyIgnored() {
        val result = AutomaticSyntaxScoringAdapter.calculate(
            inference(
                mapOf(
                    "heavy_calcification" to AutomaticFeatureEvidence(
                        AutomaticFeatureEvidence.State.PRESENT, 0.99
                    )
                )
            )
        )
        assertTrue(result is AutomaticSyntaxScoringResult.Blocked)
        assertTrue((result as AutomaticSyntaxScoringResult.Blocked).reasons.any {
            it.contains("HEAVY_CALCIFICATION_MAPPING_NOT_IMPLEMENTED")
        })
    }

    @Test
    fun invalidStenosisPrecisionIsBlockedRatherThanRounded() {
        val base = inference()
        val altered = base.copy(
            lesions = listOf(base.lesions.single().copy(
                stenosisPercent = AutomaticNumericPrediction(75.4, 0.99)
            ))
        )
        val result = AutomaticSyntaxScoringAdapter.calculate(altered)
        assertTrue(result is AutomaticSyntaxScoringResult.Blocked)
        assertTrue((result as AutomaticSyntaxScoringResult.Blocked).reasons.any {
            it.contains("STENOSIS_MUST_BE_INTEGER_PERCENT")
        })
    }

    @Test
    fun invalidAnatomicalSegmentIsBlockedByExistingCalculatorDomain() {
        val base = inference()
        val altered = base.copy(
            lesions = listOf(base.lesions.single().copy(segmentCodes = setOf("99")))
        )
        val result = AutomaticSyntaxScoringAdapter.calculate(altered)
        assertTrue(result is AutomaticSyntaxScoringResult.Blocked)
        assertTrue((result as AutomaticSyntaxScoringResult.Blocked).reasons.any {
            it.startsWith("AUTOMATIC_SYNTAX_INPUT_REJECTED")
        })
    }
}
