package com.coronaryai.syntax

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class SyntaxScoreICalculatorTest {
    private fun lesion(
        id: String,
        segments: Set<String>,
        stenosis: Int = 75,
        cto: SyntaxCtoFeatures? = null
    ) = SyntaxLesionInput(
        lesionId = id,
        segmentCodes = segments,
        stenosisPercent = stenosis,
        referenceVesselDiameterMm = 2.5,
        lesionLengthMm = 10.0,
        chronicTotalOcclusion = cto,
        modifierAssessmentConfirmed = true
    )

    private fun input(
        dominance: SyntaxCoronaryDominance,
        vararg lesions: SyntaxLesionInput
    ) = SyntaxScoreIInput(
        dominance = dominance,
        leftAndRightSystemsReviewed = true,
        lesionGroupingConfirmed = true,
        lesions = lesions.toList()
    )

    @Test
    fun lesionScoreRejectsModifierBreakdownThatDoesNotMatchTotal() {
        assertThrows(IllegalArgumentException::class.java) {
            SyntaxLesionScore(
                lesionId = "AUDIT-FAIL",
                segmentWeights = mapOf("6" to 3.5),
                stenosisMultiplier = 2,
                weightedSegmentPoints = 7.0,
                modifierPoints = 2,
                modifierDetails = mapOf("heavy_calcification" to 1),
                totalPoints = 9.0
            )
        }
    }

    @Test
    fun overallScoreRejectsTotalThatDoesNotMatchAuditedComponents() {
        val lesionScore = SyntaxLesionScore(
            lesionId = "AUDIT-OK",
            segmentWeights = mapOf("6" to 3.5),
            stenosisMultiplier = 2,
            weightedSegmentPoints = 7.0,
            modifierPoints = 1,
            modifierDetails = mapOf("thrombus" to 1),
            totalPoints = 8.0
        )
        assertThrows(IllegalArgumentException::class.java) {
            SyntaxScoreIResult(
                dominance = SyntaxCoronaryDominance.RIGHT,
                lesionScores = listOf(lesionScore),
                diffuseSmallVesselPoints = 1,
                totalScore = 8.0
            )
        }
    }

    @Test
    fun rightDominanceUsesRightCoronaryAndCircumflexWeights() {
        assertEquals(1.0, SyntaxSegmentWeightTable.weight("4", SyntaxCoronaryDominance.RIGHT)!!, 0.0)
        assertEquals(0.5, SyntaxSegmentWeightTable.weight("16b", SyntaxCoronaryDominance.RIGHT)!!, 0.0)
        assertEquals(1.5, SyntaxSegmentWeightTable.weight("11", SyntaxCoronaryDominance.RIGHT)!!, 0.0)
        assertEquals(0.5, SyntaxSegmentWeightTable.weight("14", SyntaxCoronaryDominance.RIGHT)!!, 0.0)
    }

    @Test
    fun leftDominanceUsesLeftMainAndLeftCircumflexWeights() {
        assertEquals(0.0, SyntaxSegmentWeightTable.weight("1", SyntaxCoronaryDominance.LEFT)!!, 0.0)
        assertEquals(6.0, SyntaxSegmentWeightTable.weight("5", SyntaxCoronaryDominance.LEFT)!!, 0.0)
        assertEquals(2.5, SyntaxSegmentWeightTable.weight("11", SyntaxCoronaryDominance.LEFT)!!, 0.0)
        assertEquals(1.5, SyntaxSegmentWeightTable.weight("13", SyntaxCoronaryDominance.LEFT)!!, 0.0)
        assertEquals(1.0, SyntaxSegmentWeightTable.weight("15", SyntaxCoronaryDominance.LEFT)!!, 0.0)
    }

    @Test
    fun nonApplicableSegmentsAreRejectedForDominance() {
        assertThrows(IllegalArgumentException::class.java) {
            SyntaxSegmentWeightTable.weights(setOf("15"), SyntaxCoronaryDominance.RIGHT)
        }
        assertThrows(IllegalArgumentException::class.java) {
            SyntaxSegmentWeightTable.weights(setOf("4"), SyntaxCoronaryDominance.LEFT)
        }
    }

    @Test
    fun calculatorRejectsUnreviewedModifierFieldsInsteadOfTreatingThemAsAbsent() {
        val unreviewed = SyntaxLesionInput(
            lesionId = "UNREVIEWED",
            segmentCodes = setOf("6"),
            stenosisPercent = 75,
            referenceVesselDiameterMm = 2.5
        )
        assertThrows(IllegalArgumentException::class.java) {
            SyntaxScoreICalculator.calculate(input(SyntaxCoronaryDominance.RIGHT, unreviewed))
        }
    }

    @Test
    fun scoreRejectsUnknownLesionLengthEvenWhenOtherModifiersAreConfirmed() {
        val missingLength = SyntaxLesionInput(
            lesionId = "MISSING-LENGTH",
            segmentCodes = setOf("6"),
            stenosisPercent = 75,
            referenceVesselDiameterMm = 2.5,
            modifierAssessmentConfirmed = true
        )
        assertThrows(IllegalArgumentException::class.java) {
            SyntaxScoreICalculator.calculate(input(SyntaxCoronaryDominance.RIGHT, missingLength))
        }
    }

    @Test
    fun nonOcclusiveLesionScoreIsSegmentWeightTimesTwo() {
        val result = SyntaxScoreICalculator.calculate(
            input(SyntaxCoronaryDominance.RIGHT, lesion("L1", setOf("6", "7")))
        )
        assertEquals(12.0, result.totalScore, 0.0001)
        assertEquals(12.0, result.lesionScores.single().weightedSegmentPoints, 0.0001)
        assertEquals(2, result.lesionScores.single().stenosisMultiplier)
        assertTrueResearchOnly(result)
    }

    @Test
    fun totalOcclusionUsesFiveTimesStartingSegmentWeightAndCtoModifiers() {
        val cto = SyntaxCtoFeatures(
            age = SyntaxCtoAge.MORE_THAN_THREE_MONTHS,
            bluntStump = true,
            bridgingCollaterals = false,
            nonVisibleDistalSegments = 1,
            sideBranchPattern = SyntaxCtoSideBranchPattern.NONE
        )
        val result = SyntaxScoreICalculator.calculate(
            input(SyntaxCoronaryDominance.RIGHT, lesion("CTO", setOf("6"), 100, cto))
        )
        assertEquals(20.5, result.totalScore, 0.0001)
        assertEquals(17.5, result.lesionScores.single().weightedSegmentPoints, 0.0001)
        assertEquals(3, result.lesionScores.single().modifierPoints)
        assertEquals(
            mapOf(
                "cto_age_over_three_months_or_unknown" to 1,
                "cto_blunt_stump" to 1,
                "cto_non_visible_distal_segments" to 1
            ),
            result.lesionScores.single().modifierDetails
        )
        assertEquals(result.lesionScores.single().modifierDetails.values.sum(), result.lesionScores.single().modifierPoints)
    }

    @Test
    fun unknownCtoAgeReceivesTheExplicitSyntaxIAgePointInTheTotalScore() {
        val unknownAgeCto = SyntaxCtoFeatures(
            age = SyntaxCtoAge.UNKNOWN,
            bluntStump = false,
            bridgingCollaterals = false,
            nonVisibleDistalSegments = 0,
            sideBranchPattern = SyntaxCtoSideBranchPattern.NONE
        )
        val result = SyntaxScoreICalculator.calculate(
            input(SyntaxCoronaryDominance.RIGHT, lesion("CTO-UNKNOWN-AGE", setOf("6"), 100, unknownAgeCto))
        )
        assertEquals(18.5, result.totalScore, 0.0001)
        assertEquals(1, result.lesionScores.single().modifierPoints)
        assertEquals(
            mapOf("cto_age_over_three_months_or_unknown" to 1),
            result.lesionScores.single().modifierDetails
        )
    }

    @Test
    fun diffuseSmallVesselPointsAreGlobalAndRequireSeventyFivePercentLength() {
        val result = SyntaxScoreICalculator.calculate(
            SyntaxScoreIInput(
                dominance = SyntaxCoronaryDominance.RIGHT,
                leftAndRightSystemsReviewed = true,
                lesionGroupingConfirmed = true,
                lesions = listOf(lesion("L1", setOf("6"))),
                diffuseSmallVesselSegments = listOf(
                    SyntaxDiffuseSmallVesselSegment("7", 75.0, "L1", confirmedDistalToAssociatedLesion = true),
                    SyntaxDiffuseSmallVesselSegment("8", 74.9, "L1", confirmedDistalToAssociatedLesion = true)
                )
            )
        )
        assertEquals(1, result.diffuseSmallVesselPoints)
        assertEquals(8.0, result.totalScore, 0.0001)
    }

    @Test
    fun diffuseSmallVesselPointsAreNotRepeatedForEachLesion() {
        val result = SyntaxScoreICalculator.calculate(
            SyntaxScoreIInput(
                dominance = SyntaxCoronaryDominance.RIGHT,
                leftAndRightSystemsReviewed = true,
                lesionGroupingConfirmed = true,
                lesions = listOf(
                    lesion("L1", setOf("6")),
                    lesion("L2", setOf("7"))
                ),
                diffuseSmallVesselSegments = listOf(
                    SyntaxDiffuseSmallVesselSegment("8", 80.0, "L1", confirmedDistalToAssociatedLesion = true)
                )
            )
        )
        assertEquals(1, result.diffuseSmallVesselPoints)
        assertEquals(13.0, result.totalScore, 0.0001)
    }

    @Test
    fun diffuseDiseaseIsNotScoredForTotalOcclusionVessel() {
        val cto = SyntaxCtoFeatures(
            age = SyntaxCtoAge.THREE_MONTHS_OR_LESS,
            bluntStump = false,
            bridgingCollaterals = false,
            nonVisibleDistalSegments = 0,
            sideBranchPattern = SyntaxCtoSideBranchPattern.NONE
        )
        val input = SyntaxScoreIInput(
            dominance = SyntaxCoronaryDominance.RIGHT,
            leftAndRightSystemsReviewed = true,
            lesionGroupingConfirmed = true,
            lesions = listOf(lesion("CTO", setOf("6"), 100, cto)),
            diffuseSmallVesselSegments = listOf(
                SyntaxDiffuseSmallVesselSegment("7", 80.0, "CTO", confirmedDistalToAssociatedLesion = true)
            )
        )
        assertThrows(IllegalArgumentException::class.java) {
            SyntaxScoreICalculator.calculate(input)
        }
    }

    @Test
    fun ctoCannotIncludeDistalSegmentsInLesionSegmentSet() {
        val cto = SyntaxCtoFeatures(
            age = SyntaxCtoAge.THREE_MONTHS_OR_LESS,
            bluntStump = false,
            bridgingCollaterals = false,
            nonVisibleDistalSegments = 0,
            sideBranchPattern = SyntaxCtoSideBranchPattern.NONE
        )
        assertThrows(IllegalArgumentException::class.java) {
            SyntaxScoreICalculator.calculate(
                input(SyntaxCoronaryDominance.RIGHT, lesion("CTO", setOf("6", "7"), 100, cto))
            )
        }
    }

    private fun assertTrueResearchOnly(result: SyntaxScoreIResult) {
        org.junit.Assert.assertTrue(result.researchOnly)
        org.junit.Assert.assertTrue(result.requiresSpecialistConfirmation)
    }

    @Test
    fun calculatorRejectsPendingSerialLesionReview() {
        val l1 = lesion("L1", setOf("6"))
        val l2 = lesion("L2", setOf("7"))
        val input = SyntaxScoreIInput(
            dominance = SyntaxCoronaryDominance.RIGHT,
            leftAndRightSystemsReviewed = true,
            lesionGroupingConfirmed = true,
            lesions = listOf(l1, l2),
            lesionSeparationReviews = listOf(
                SyntaxLesionSeparationReview("L1", "L2", 3.0)
            )
        )
        assertThrows(IllegalArgumentException::class.java) {
            SyntaxScoreICalculator.calculate(input)
        }
    }

    @Test
    fun stenosisThresholdsKeepFiftyThroughNinetyNineAtTwoAndTotalOcclusionAtFive() {
        val atFifty = SyntaxLesionRuleCalculator.calculate(lesion("L50", setOf("6"), 50))
        val atNinetyNine = SyntaxLesionRuleCalculator.calculate(lesion("L99", setOf("6"), 99))
        val atOneHundred = SyntaxLesionRuleCalculator.calculate(
            lesion(
                "L100",
                setOf("6"),
                100,
                SyntaxCtoFeatures(
                    age = SyntaxCtoAge.THREE_MONTHS_OR_LESS,
                    bluntStump = false,
                    bridgingCollaterals = false,
                    nonVisibleDistalSegments = 0,
                    sideBranchPattern = SyntaxCtoSideBranchPattern.NONE
                )
            )
        )
        assertEquals(2, atFifty.stenosisMultiplier)
        assertEquals(2, atNinetyNine.stenosisMultiplier)
        assertEquals(5, atOneHundred.stenosisMultiplier)
    }

    @Test
    fun segmentWeightTableRejectsUnknownSegmentCodesForBothDominancePatterns() {
        assertThrows(IllegalArgumentException::class.java) {
            SyntaxSegmentWeightTable.weights(setOf("99"), SyntaxCoronaryDominance.RIGHT)
        }
        assertThrows(IllegalArgumentException::class.java) {
            SyntaxSegmentWeightTable.weights(setOf("99"), SyntaxCoronaryDominance.LEFT)
        }
    }

    @Test
    fun leftDominanceRcaSegmentsRemainExplicitZeroWeightAndDoNotAddScore() {
        val weights = SyntaxSegmentWeightTable.weights(
            setOf("1", "2", "3"),
            SyntaxCoronaryDominance.LEFT
        )
        assertEquals(mapOf("1" to 0.0, "2" to 0.0, "3" to 0.0), weights)

        val score = SyntaxScoreICalculator.calculate(
            input(
                SyntaxCoronaryDominance.LEFT,
                lesion("LEFT-RCA-ZERO", setOf("1", "2", "3"))
            )
        )
        assertEquals(0.0, score.totalScore, 0.0001)
    }

    @Test
    fun leftDominanceRejectsRightPdaAndRightPosterolateralSegments() {
        listOf("4", "16", "16a", "16b", "16c").forEach { segment ->
            assertThrows(IllegalArgumentException::class.java) {
                SyntaxSegmentWeightTable.weights(setOf(segment), SyntaxCoronaryDominance.LEFT)
            }
        }
    }

    @Test
    fun rightDominanceRejectsLeftDominantPdaSegmentFifteen() {
        assertThrows(IllegalArgumentException::class.java) {
            SyntaxSegmentWeightTable.weights(setOf("15"), SyntaxCoronaryDominance.RIGHT)
        }
    }

    @Test
    fun everySegmentWeightMatchesThePublishedRightAndLeftDominanceTable() {
        val rightExpected = mapOf(
            "1" to 1.0, "2" to 1.0, "3" to 1.0, "4" to 1.0,
            "16" to 0.5, "16a" to 0.5, "16b" to 0.5, "16c" to 0.5,
            "5" to 5.0,
            "6" to 3.5, "7" to 2.5, "8" to 1.0,
            "9" to 1.0, "9a" to 1.0, "10" to 0.5, "10a" to 0.5,
            "11" to 1.5, "12" to 1.0, "12a" to 1.0, "12b" to 1.0,
            "13" to 0.5, "14" to 0.5, "14a" to 0.5, "14b" to 0.5
        )
        val leftExpected = mapOf(
            "1" to 0.0, "2" to 0.0, "3" to 0.0,
            "5" to 6.0,
            "6" to 3.5, "7" to 2.5, "8" to 1.0,
            "9" to 1.0, "9a" to 1.0, "10" to 0.5, "10a" to 0.5,
            "11" to 2.5, "12" to 1.0, "12a" to 1.0, "12b" to 1.0,
            "13" to 1.5, "14" to 1.0, "14a" to 1.0, "14b" to 1.0,
            "15" to 1.0
        )
        assertEquals(
            rightExpected,
            SyntaxSegmentWeightTable.weights(rightExpected.keys, SyntaxCoronaryDominance.RIGHT)
        )
        assertEquals(
            leftExpected,
            SyntaxSegmentWeightTable.weights(leftExpected.keys, SyntaxCoronaryDominance.LEFT)
        )
    }
}
