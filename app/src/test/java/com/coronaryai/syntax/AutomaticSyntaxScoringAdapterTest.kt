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
    fun advancedModifierIsMappedRatherThanSilentlyIgnored() {
        val result = AutomaticSyntaxScoringAdapter.calculate(
            inference(mapOf("heavy_calcification" to AutomaticFeatureEvidence(
                AutomaticFeatureEvidence.State.PRESENT, 0.99
            )))
        )
        assertTrue(result is AutomaticSyntaxScoringResult.Scored)
        assertEquals(
            2,
            (result as AutomaticSyntaxScoringResult.Scored).score.lesionScores.single()
                .modifierDetails["heavy_calcification"]
        )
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
    @Test
    fun mapsHeavyCalcificationIntoAuditedModifierPoints() {
        val result = AutomaticSyntaxScoringAdapter.calculate(
            inference(mapOf("heavy_calcification" to AutomaticFeatureEvidence(
                AutomaticFeatureEvidence.State.PRESENT, 0.99
            )))
        )
        assertTrue(result is AutomaticSyntaxScoringResult.Scored)
        val details = (result as AutomaticSyntaxScoringResult.Scored).score.lesionScores.single().modifierDetails
        assertEquals(2, details["heavy_calcification"])
    }

    @Test
    fun mapsCompleteMachineCtoEvidenceIntoSyntaxRuleCalculator() {
        val base = inference(mapOf("chronic_total_occlusion" to AutomaticFeatureEvidence(
            AutomaticFeatureEvidence.State.PRESENT, 0.99
        )))
        val lesion = base.lesions.single().copy(
            stenosisPercent = AutomaticNumericPrediction(100.0, 0.99),
            cto = AutomaticCtoEvidence(
                age = AutomaticPrediction(SyntaxCtoAge.THREE_MONTHS_OR_LESS, 0.99),
                bluntStump = AutomaticPrediction(true, 0.99),
                bridgingCollaterals = AutomaticPrediction(false, 0.99),
                nonVisibleDistalSegments = AutomaticNumericPrediction(0.0, 0.99),
                sideBranchAtOcclusion = AutomaticPrediction(false, 0.99),
                sideBranchPattern = AutomaticPrediction(SyntaxCtoSideBranchPattern.NONE, 0.99)
            )
        )
        val result = AutomaticSyntaxScoringAdapter.calculate(base.copy(lesions = listOf(lesion)))
        assertTrue(result is AutomaticSyntaxScoringResult.Scored)
        val details = (result as AutomaticSyntaxScoringResult.Scored).score.lesionScores.single().modifierDetails
        assertEquals(1, details["cto_blunt_stump"])
    }

    @Test
    fun mapsStructuredBifurcationAndMedinaEvidence() {
        val base = inference(mapOf("bifurcation" to AutomaticFeatureEvidence(
            AutomaticFeatureEvidence.State.PRESENT, 0.99
        )))
        val lesion = base.lesions.single().copy(
            segmentCodes = setOf("5", "6", "11"),
            bifurcation = AutomaticBifurcationEvidence(
                medina = AutomaticPrediction("1,1,1", 0.99),
                angleBelow70Degrees = AutomaticPrediction(true, 0.99),
                junction = AutomaticPrediction(SyntaxBifurcationJunction.LM_LAD_LCX, 0.99),
                distalMainVesselDiameterMm = AutomaticNumericPrediction(2.7, 0.99),
                sideBranchDiameterMm = AutomaticNumericPrediction(2.1, 0.99),
                distanceFromBifurcationPointMm = AutomaticNumericPrediction(2.0, 0.99),
                medinaSegmentOrder = listOf("5", "6", "11")
            )
        )
        val result = AutomaticSyntaxScoringAdapter.calculate(base.copy(lesions = listOf(lesion)))
        assertTrue(result is AutomaticSyntaxScoringResult.Scored)
        val details = (result as AutomaticSyntaxScoringResult.Scored).score.lesionScores.single().modifierDetails
        assertEquals(2, details["bifurcation_medina"])
        assertEquals(1, details["bifurcation_angle_below_70"])
    }

    @Test
    fun invalidAdvancedFeatureParametersReturnBlockedInsteadOfThrowing() {
        val base = inference(mapOf("bifurcation" to AutomaticFeatureEvidence(
            AutomaticFeatureEvidence.State.PRESENT, 0.99
        )))
        val lesion = base.lesions.single().copy(
            segmentCodes = setOf("5", "6", "11"),
            bifurcation = AutomaticBifurcationEvidence(
                medina = AutomaticPrediction("not-a-medina-pattern", 0.99),
                angleBelow70Degrees = AutomaticPrediction(true, 0.99),
                junction = AutomaticPrediction(SyntaxBifurcationJunction.LM_LAD_LCX, 0.99),
                distalMainVesselDiameterMm = AutomaticNumericPrediction(2.7, 0.99),
                sideBranchDiameterMm = AutomaticNumericPrediction(2.1, 0.99),
                distanceFromBifurcationPointMm = AutomaticNumericPrediction(2.0, 0.99),
                medinaSegmentOrder = listOf("5", "6", "11")
            )
        )
        val result = AutomaticSyntaxScoringAdapter.calculate(base.copy(lesions = listOf(lesion)))
        assertTrue(result is AutomaticSyntaxScoringResult.Blocked)
    }

    @Test
    fun mapsAutomaticProximalTortuosityBendCounts() {
        val base = inference(mapOf("severe_proximal_tortuosity" to AutomaticFeatureEvidence(
            AutomaticFeatureEvidence.State.PRESENT, 0.99
        )))
        val lesion = base.lesions.single().copy(
            proximalBendsAtLeast90Degrees = AutomaticNumericPrediction(1.0, 0.99),
            proximalBends45To89Degrees = AutomaticNumericPrediction(0.0, 0.99)
        )
        val result = AutomaticSyntaxScoringAdapter.calculate(base.copy(lesions = listOf(lesion)))
        assertTrue(result is AutomaticSyntaxScoringResult.Scored)
        assertEquals(
            2,
            (result as AutomaticSyntaxScoringResult.Scored).score.lesionScores.single()
                .modifierDetails["severe_proximal_tortuosity"]
        )
    }

    @Test
    fun mapsAutomaticAortoOstialEvidenceAndMeasuredDistance() {
        val base = inference(mapOf("aorto_ostial" to AutomaticFeatureEvidence(
            AutomaticFeatureEvidence.State.PRESENT, 0.99
        )))
        val lesion = base.lesions.single().copy(
            segmentCodes = setOf("1"),
            aortoOstialDistanceFromOriginMm = AutomaticNumericPrediction(2.0, 0.99)
        )
        val result = AutomaticSyntaxScoringAdapter.calculate(base.copy(lesions = listOf(lesion)))
        assertTrue(result is AutomaticSyntaxScoringResult.Scored)
        assertEquals(
            1,
            (result as AutomaticSyntaxScoringResult.Scored).score.lesionScores.single()
                .modifierDetails["aorto_ostial"]
        )
    }

    @Test
    fun mapsAutomaticTrifurcationEvidenceAndBranchDiameters() {
        val base = inference(mapOf("trifurcation" to AutomaticFeatureEvidence(
            AutomaticFeatureEvidence.State.PRESENT, 0.99
        )))
        val lesion = base.lesions.single().copy(
            segmentCodes = setOf("3", "4", "16"),
            trifurcation = AutomaticTrifurcationEvidence(
                junction = AutomaticPrediction(SyntaxTrifurcationJunction.RCA_PDA_PL, 0.99),
                diseasedSegmentCount = AutomaticNumericPrediction(3.0, 0.99),
                branchDiametersMm = listOf(2.6, 2.3, 2.0).map {
                    AutomaticNumericPrediction(it, 0.99)
                }
            )
        )
        val result = AutomaticSyntaxScoringAdapter.calculate(base.copy(lesions = listOf(lesion)))
        assertTrue(result is AutomaticSyntaxScoringResult.Scored)
        assertEquals(
            5,
            (result as AutomaticSyntaxScoringResult.Scored).score.lesionScores.single()
                .modifierDetails["trifurcation"]
        )
    }

    @Test
    fun rejectsTortuosityModifierWhenOfficialBendThresholdIsNotMet() {
        val base = inference(mapOf("severe_proximal_tortuosity" to AutomaticFeatureEvidence(
            AutomaticFeatureEvidence.State.PRESENT, 0.99
        )))
        val lesion = base.lesions.single().copy(
            proximalBendsAtLeast90Degrees = AutomaticNumericPrediction(0.0, 0.99),
            proximalBends45To89Degrees = AutomaticNumericPrediction(2.0, 0.99)
        )
        val result = AutomaticSyntaxScoringAdapter.calculate(base.copy(lesions = listOf(lesion)))
        assertTrue(result is AutomaticSyntaxScoringResult.Blocked)
        assertTrue((result as AutomaticSyntaxScoringResult.Blocked).reasons.contains(
            "LESION_1_TORTUOSITY_THRESHOLD_NOT_MET"
        ))
    }

}
