package com.coronaryai.syntax

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutomaticSyntaxInferenceTest {
    private fun readyInference(
        modifierState: AutomaticFeatureEvidence.State = AutomaticFeatureEvidence.State.ABSENT,
        modifierConfidence: Double = 0.98,
        stenosisConfidence: Double = 0.98
    ) = AutomaticSyntaxInference(
        modelId = "coronary-syntax-research",
        modelRevision = "sha256:" + "b".repeat(64),
        sourceImageSha256 = "a".repeat(64),
        dominance = AutomaticPrediction(SyntaxCoronaryDominance.RIGHT, 0.99),
        leftCoronarySystemCovered = AutomaticPrediction(true, 0.98),
        rightCoronarySystemCovered = AutomaticPrediction(true, 0.98),
        lesionGroupingResolved = AutomaticPrediction(true, 0.97),
        diffuseSmallVesselAssessmentComplete = AutomaticPrediction(true, 0.97),
        lesions = listOf(
            AutomaticSyntaxLesion(
                lesionId = "AUTO-1",
                segmentCodes = setOf("6"),
                stenosisPercent = AutomaticNumericPrediction(75.0, stenosisConfidence),
                referenceVesselDiameterMm = AutomaticNumericPrediction(2.7, 0.97),
                lesionLengthMm = AutomaticNumericPrediction(14.0, 0.96),
                modifiers = AutomaticSyntaxLesion.REQUIRED_MODIFIERS.associateWith {
                    AutomaticFeatureEvidence(modifierState, modifierConfidence)
                }
            )
        ),
        diffuseSmallVesselSegments = emptyList()
    )

    @Test
    fun completeHighConfidenceMachineInferencePassesWithoutSpecialistApproval() {
        val result = AutomaticSyntaxReadinessGate.evaluate(readyInference())
        assertTrue(result is AutomaticSyntaxReadiness.Ready)
        assertEquals(1, (result as AutomaticSyntaxReadiness.Ready).lesionCount)
    }

    @Test
    fun uncertainModifierBlocksAutomaticScoringReadiness() {
        val result = AutomaticSyntaxReadinessGate.evaluate(
            readyInference(modifierState = AutomaticFeatureEvidence.State.UNCERTAIN)
        )
        assertTrue(result is AutomaticSyntaxReadiness.Blocked)
        assertTrue((result as AutomaticSyntaxReadiness.Blocked).reasons.any {
            it.contains("MODIFIER_") && it.endsWith("_UNCERTAIN")
        })
    }

    @Test
    fun missingModifierAssessmentIsNotTreatedAsAbsent() {
        val inference = readyInference().copy(
            lesions = listOf(
                readyInference().lesions.single().copy(
                    modifiers = readyInference().lesions.single().modifiers - "thrombus"
                )
            )
        )
        val result = AutomaticSyntaxReadinessGate.evaluate(inference)
        assertTrue(result is AutomaticSyntaxReadiness.Blocked)
        assertTrue((result as AutomaticSyntaxReadiness.Blocked).reasons.contains(
            "LESION_1_MODIFIERS_NOT_FULLY_ASSESSED"
        ))
    }

    @Test
    fun lowConfidenceAndIncompleteCoronaryCoverageAreBlocked() {
        val inference = readyInference(stenosisConfidence = 0.60).copy(
            rightCoronarySystemCovered = AutomaticPrediction(false, 0.99)
        )
        val result = AutomaticSyntaxReadinessGate.evaluate(inference)
        assertTrue(result is AutomaticSyntaxReadiness.Blocked)
        val reasons = (result as AutomaticSyntaxReadiness.Blocked).reasons
        assertTrue(reasons.contains("RIGHT_SYSTEM_COVERAGE_NOT_CONFIRMED_BY_MODEL"))
        assertTrue(reasons.contains("LESION_1_STENOSIS_INVALID_OR_UNCERTAIN"))
    }

    @Test
    fun mutableOrShortModelRevisionIsRejected() {
        val inference = readyInference().copy(modelRevision = "latest")
        val result = AutomaticSyntaxReadinessGate.evaluate(inference)
        assertTrue(result is AutomaticSyntaxReadiness.Blocked)
        assertTrue((result as AutomaticSyntaxReadiness.Blocked).reasons.contains(
            "IMMUTABLE_MODEL_REVISION_REQUIRED"
        ))
    }

    @Test
    fun unsupportedSchemaVersionIsRejected() {
        val inference = readyInference().copy(schemaVersion = 2)
        val result = AutomaticSyntaxReadinessGate.evaluate(inference)
        assertTrue(result is AutomaticSyntaxReadiness.Blocked)
        assertTrue((result as AutomaticSyntaxReadiness.Blocked).reasons.contains("UNSUPPORTED_SCHEMA_VERSION"))
    }

    @Test
    fun invalidConfidenceThresholdIsRejected() {
        assertFalse(runCatching {
            AutomaticSyntaxReadinessGate.evaluate(readyInference(), 1.5)
        }.isSuccess)
    }
}
