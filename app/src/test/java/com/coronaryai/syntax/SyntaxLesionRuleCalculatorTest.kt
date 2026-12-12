package com.coronaryai.syntax

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class SyntaxLesionRuleCalculatorTest {
    private fun lesion(
        stenosis: Int = 75,
        bifurcation: SyntaxBifurcationFeatures? = null,
        trifurcation: Int? = null,
        cto: SyntaxCtoFeatures? = null,
        length: Double? = 10.0,
        aortoOstial: Boolean = false,
        tortuosity: Boolean = false,
        bendsAtLeast90: Int = if (tortuosity) 1 else 0,
        bends45To89: Int = 0,
        calcification: Boolean = false,
        thrombus: Boolean = false
    ) = SyntaxLesionInput(
        lesionId = "L1",
        segmentCodes = when {
            bifurcation != null -> bifurcation.medinaSegmentOrder.filterIndexed { index, _ ->
                bifurcation.medina.split(",")[index] == "1"
            }.toSet()
            trifurcation != null -> SyntaxTrifurcationJunction.LM_LAD_LCX_INTERMEDIATE
                .segmentCodes.toList().take(trifurcation).toSet()
            aortoOstial -> setOf("1")
            else -> setOf("6")
        },
        stenosisPercent = stenosis,
        referenceVesselDiameterMm = 2.5,
        lesionLengthMm = length,
        bifurcation = bifurcation,
        trifurcationDiseasedSegmentCount = trifurcation,
        trifurcationJunction = if (trifurcation == null) null
            else SyntaxTrifurcationJunction.LM_LAD_LCX_INTERMEDIATE,
        trifurcationBranchDiametersMm = if (trifurcation == null) emptyList()
            else listOf(2.5, 2.4, 2.2),
        aortoOstial = aortoOstial,
        aortoOstialDistanceFromOriginMm = if (aortoOstial) 2.0 else null,
        proximalBendsAtLeast90Degrees = bendsAtLeast90,
        proximalBends45To89Degrees = bends45To89,
        heavyCalcification = calcification,
        thrombus = thrombus,
        chronicTotalOcclusion = cto,
        modifierAssessmentConfirmed = true
    )

    @Test
    fun rejectsUnreviewedModifierFieldsRatherThanScoringThemAsAbsent() {
        val unreviewed = SyntaxLesionInput(
            lesionId = "UNREVIEWED",
            segmentCodes = setOf("6"),
            stenosisPercent = 75,
            referenceVesselDiameterMm = 2.5
        )
        assertThrows(IllegalArgumentException::class.java) {
            SyntaxLesionRuleCalculator.calculate(unreviewed)
        }
    }

    @Test
    fun rejectsMissingLesionLengthInsteadOfTreatingItAsBelowThreshold() {
        val missingLength = SyntaxLesionInput(
            lesionId = "MISSING-LENGTH",
            segmentCodes = setOf("6"),
            stenosisPercent = 75,
            referenceVesselDiameterMm = 2.5,
            modifierAssessmentConfirmed = true
        )
        assertThrows(IllegalArgumentException::class.java) {
            SyntaxLesionRuleCalculator.calculate(missingLength)
        }
    }

    @Test
    fun significantNonOcclusiveLesionUsesMultiplierTwo() {
        assertEquals(2, SyntaxLesionRuleCalculator.calculate(lesion()).stenosisMultiplier)
    }

    @Test
    fun totalOcclusionUsesMultiplierFiveAndCtoModifiers() {
        val cto = SyntaxCtoFeatures(
            age = SyntaxCtoAge.MORE_THAN_THREE_MONTHS,
            bluntStump = true,
            bridgingCollaterals = true,
            nonVisibleDistalSegments = 2,
            sideBranchPattern = SyntaxCtoSideBranchPattern.ONLY_BELOW_1_5_MM,
            sideBranchAtOcclusion = true
        )
        val result = SyntaxLesionRuleCalculator.calculate(lesion(stenosis = 100, cto = cto))
        assertEquals(5, result.stenosisMultiplier)
        assertEquals(6, result.modifierPoints)
    }

    @Test
    fun unknownCtoAgeReceivesTheExplicitSyntaxIAgePoint() {
        val unknownAge = SyntaxCtoFeatures(
            age = SyntaxCtoAge.UNKNOWN,
            bluntStump = false,
            bridgingCollaterals = false,
            nonVisibleDistalSegments = 0,
            sideBranchPattern = SyntaxCtoSideBranchPattern.NONE
        )
        val result = SyntaxLesionRuleCalculator.calculate(lesion(stenosis = 100, cto = unknownAge))
        assertEquals(1, result.modifierPoints)
        assertEquals(
            mapOf("cto_age_over_three_months_or_unknown" to 1),
            result.modifierDetails
        )
    }

    @Test
    fun ctoSideBranchModifierRequiresPresenceAtOcclusionAndUsesOfficialSizeRules() {
        fun modifier(pattern: SyntaxCtoSideBranchPattern): Int {
            val cto = SyntaxCtoFeatures(
                age = SyntaxCtoAge.THREE_MONTHS_OR_LESS,
                bluntStump = false,
                bridgingCollaterals = false,
                nonVisibleDistalSegments = 0,
                sideBranchPattern = pattern,
                sideBranchAtOcclusion = true
            )
            val bifurcation = if (pattern == SyntaxCtoSideBranchPattern.BOTH_BELOW_AND_AT_LEAST_1_5_MM ||
                pattern == SyntaxCtoSideBranchPattern.ONLY_AT_LEAST_1_5_MM
            ) SyntaxBifurcationFeatures(
                medina = "1,0,0",
                angleBelow70Degrees = false,
                junction = SyntaxBifurcationJunction.LAD_PROX_MID_D1,
                distanceFromBifurcationPointMm = 2.0,
                distalMainVesselDiameterMm = 2.5,
                sideBranchDiameterMm = 2.0
            ) else null
            return SyntaxLesionRuleCalculator.calculate(
                lesion(stenosis = 100, cto = cto, bifurcation = bifurcation)
            ).modifierDetails["cto_side_branch"] ?: 0
        }
        assertEquals(1, modifier(SyntaxCtoSideBranchPattern.ONLY_BELOW_1_5_MM))
        assertEquals(1, modifier(SyntaxCtoSideBranchPattern.BOTH_BELOW_AND_AT_LEAST_1_5_MM))
        assertEquals(0, modifier(SyntaxCtoSideBranchPattern.ONLY_AT_LEAST_1_5_MM))
    }

    @Test
    fun bifurcationMedinaAndAngleAreAdded() {
        val result = SyntaxLesionRuleCalculator.calculate(
            lesion(bifurcation = SyntaxBifurcationFeatures(
                "1,1,1", true, SyntaxBifurcationJunction.LM_LAD_LCX,
                distanceFromBifurcationPointMm = 2.0,
                distalMainVesselDiameterMm = 2.5,
                sideBranchDiameterMm = 2.0
            ))
        )
        assertEquals(3, result.modifierPoints)
    }

    @Test
    fun trifurcationPointsDependOnDiseasedSegmentCount() {
        assertEquals(6, SyntaxLesionRuleCalculator.calculate(lesion(trifurcation = 4)).modifierPoints)
    }

    @Test
    fun lesionModifiersUseDocumentedThresholds() {
        val result = SyntaxLesionRuleCalculator.calculate(
            lesion(
                length = 20.1,
                aortoOstial = true,
                tortuosity = true,
                calcification = true,
                thrombus = true
            )
        )
        assertEquals(7, result.modifierPoints)
    }

    @Test
    fun severeTortuosityRequiresOneNinetyDegreeBendOrThreeModerateBends() {
        val oneSevereBend = SyntaxLesionRuleCalculator.calculate(
            lesion(tortuosity = false, bendsAtLeast90 = 1)
        )
        val twoModerateBends = SyntaxLesionRuleCalculator.calculate(
            lesion(tortuosity = false, bends45To89 = 2)
        )
        val threeModerateBends = SyntaxLesionRuleCalculator.calculate(
            lesion(tortuosity = false, bends45To89 = 3)
        )
        assertEquals(2, oneSevereBend.modifierPoints)
        assertEquals(0, twoModerateBends.modifierPoints)
        assertEquals(2, threeModerateBends.modifierPoints)
    }

    @Test
    fun exactTwentyMillimetresDoesNotReceiveLengthPoint() {
        val result = SyntaxLesionRuleCalculator.calculate(lesion(length = 20.0))
        assertEquals(0, result.modifierPoints)
    }
}
