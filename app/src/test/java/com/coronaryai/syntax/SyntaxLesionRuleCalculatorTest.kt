package com.coronaryai.syntax

import org.junit.Assert.assertEquals
import org.junit.Test

class SyntaxLesionRuleCalculatorTest {
    private fun lesion(
        stenosis: Int = 75,
        bifurcation: SyntaxBifurcationFeatures? = null,
        trifurcation: Int? = null,
        cto: SyntaxCtoFeatures? = null,
        length: Double? = null,
        aortoOstial: Boolean = false,
        tortuosity: Boolean = false,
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
        trifurcationDiseasedSegmentDiametersMm = if (trifurcation == null) emptyMap()
            else SyntaxTrifurcationJunction.LM_LAD_LCX_INTERMEDIATE.segmentCodes
                .toList().take(trifurcation).associateWith { 2.5 },
        aortoOstial = aortoOstial,
        severeProximalTortuosity = tortuosity,
        heavyCalcification = calcification,
        thrombus = thrombus,
        chronicTotalOcclusion = cto
    )

    @Test
    fun significantNonOcclusiveLesionUsesMultiplierTwo() {
        assertEquals(2, SyntaxLesionRuleCalculator.calculate(lesion()).stenosisMultiplier)
    }

    @Test
    fun totalOcclusionUsesMultiplierFiveAndCtoModifiers() {
        val cto = SyntaxCtoFeatures(
            age = SyntaxCtoAge.UNKNOWN,
            bluntStump = true,
            bridgingCollaterals = true,
            nonVisibleDistalSegments = 2,
            sideBranchPattern = SyntaxCtoSideBranchPattern.ONLY_BELOW_1_5_MM
        )
        val result = SyntaxLesionRuleCalculator.calculate(lesion(stenosis = 100, cto = cto))
        assertEquals(5, result.stenosisMultiplier)
        assertEquals(6, result.modifierPoints)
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
    fun exactTwentyMillimetresDoesNotReceiveLengthPoint() {
        val result = SyntaxLesionRuleCalculator.calculate(lesion(length = 20.0))
        assertEquals(0, result.modifierPoints)
    }
}
