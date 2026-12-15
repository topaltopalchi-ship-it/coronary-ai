package com.coronaryai.syntax

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SyntaxScoreIReviewServiceTest {
    private val approval = SyntaxScoreISpecialistApproval(
        coronaryDominanceConfirmed = true,
        bothCoronarySystemsReviewed = true,
        lesionSegmentsConfirmed = true,
        stenosisSeverityConfirmed = true,
        lesionMorphologyAndModifiersConfirmed = true,
        serialLesionGroupingConfirmed = true,
        diffuseSmallVesselFindingsConfirmed = true
    )

    private fun input() = SyntaxScoreIInput(
        dominance = SyntaxCoronaryDominance.RIGHT,
        leftAndRightSystemsReviewed = true,
        lesionGroupingConfirmed = true,
        lesions = listOf(
            SyntaxLesionInput(
                lesionId = "LAD-1",
                segmentCodes = setOf("6", "7"),
                stenosisPercent = 75,
                referenceVesselDiameterMm = 2.5
            )
        )
    )

    @Test
    fun incompleteSpecialistApprovalBlocksScoring() {
        val incomplete = approval.copy(stenosisSeverityConfirmed = false)
        assertFalse(incomplete.isComplete)
        assertThrows(IllegalArgumentException::class.java) {
            SyntaxScoreIReviewService.calculateAfterSpecialistApproval(input(), incomplete)
        }
    }

    @Test
    fun fullyApprovedInputsProduceAuditableResearchReport() {
        val report = SyntaxScoreIReviewService.calculateAfterSpecialistApproval(input(), approval)
        assertTrue(report.specialistApproval.isComplete)
        assertTrue(report.researchOnly)
        assertFalse(report.clinicalUsePermitted)
        assertEquals(SyntaxScoreIReviewService.CALCULATOR_VERSION, report.calculatorVersion)
        assertEquals(12.0, report.result.totalScore, 0.0001)
        assertEquals("LAD-1", report.result.lesionScores.single().lesionId)
        assertEquals(12.0, report.result.lesionScores.single().weightedSegmentPoints, 0.0001)
    }

    @Test
    fun reportCannotBeConstructedWithIncompleteApproval() {
        assertThrows(IllegalArgumentException::class.java) {
            SyntaxScoreIApprovedReport(
                calculatorVersion = SyntaxScoreIReviewService.CALCULATOR_VERSION,
                result = SyntaxScoreICalculator.calculate(input()),
                specialistApproval = approval.copy(lesionSegmentsConfirmed = false)
            )
        }
    }
}
