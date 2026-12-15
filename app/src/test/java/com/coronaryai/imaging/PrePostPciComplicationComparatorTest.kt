package com.coronaryai.imaging

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PrePostPciComplicationComparatorTest {
    private fun pre(
        segment: String = "LAD-7",
        view: String = "LAO-CRA",
        time: Long = 1_000L,
        finding: Boolean = false,
        reviewer: String = "reviewer-a",
        usable: Boolean = true
    ) = ProcedurePhaseObservation(
        phase = ProcedureImagePhase.PRE_PROCEDURE,
        procedureId = "pci-123",
        sourceId = "pre-series",
        viewIdentifier = view,
        vesselSegmentId = segment,
        acquisitionTimeEpochMillis = time,
        qualityUsable = usable,
        findingPresent = finding,
        positiveVisualEvidence = finding,
        reviewerReference = reviewer
    )

    private fun post(
        segment: String = "LAD-7",
        view: String = "LAO-CRA",
        time: Long = 2_000L,
        finding: Boolean = true,
        visual: Boolean = true,
        reviewer: String = "reviewer-b",
        usable: Boolean = true,
        findingType: CoronaryComplicationType? = if (finding) CoronaryComplicationType.PERFORATION else null
    ) = ProcedurePhaseObservation(
        phase = ProcedureImagePhase.POST_PROCEDURE,
        procedureId = "pci-123",
        sourceId = "post-series",
        viewIdentifier = view,
        vesselSegmentId = segment,
        acquisitionTimeEpochMillis = time,
        qualityUsable = usable,
        findingPresent = finding,
        positiveVisualEvidence = visual,
        reviewerReference = reviewer,
        findingType = findingType
    )

    @Test
    fun flagsPossibleNewFindingForSpecialistReviewOnly() {
        val result = PrePostPciComplicationComparator.compare(pre(), post())
        assertEquals(
            PrePostComparisonGate.POSSIBLE_NEW_POST_PROCEDURE_FINDING_FOR_SPECIALIST_REVIEW,
            result.gate
        )
        assertFalse(result.causationEstablished)
        assertFalse(result.clinicalDiagnosisEstablished)
        assertTrue(result.researchOnly)
    }

    @Test
    fun doesNotFlagWhenNoPostProcedureFindingIsIdentified() {
        val result = PrePostPciComplicationComparator.compare(pre(), post(finding = false))
        assertEquals(
            PrePostComparisonGate.NO_NEW_FINDING_IDENTIFIED_IN_REVIEWED_PAIR,
            result.gate
        )
    }

    @Test
    fun refusesComparisonWhenBaselineAlreadyHasFinding() {
        val result = PrePostPciComplicationComparator.compare(pre(finding = true), post())
        assertEquals(PrePostComparisonGate.INDETERMINATE, result.gate)
        assertTrue(result.issues.contains(PrePostComparisonIssue.BASELINE_FINDING_PRESENT))
    }

    @Test
    fun refusesDifferentProcedureViewOrSegment() {
        val differentProcedure = post().copy(procedureId = "pci-other")
        assertTrue(
            PrePostPciComplicationComparator.compare(pre(), differentProcedure)
                .issues.contains(PrePostComparisonIssue.DIFFERENT_PROCEDURE)
        )
        assertTrue(
            PrePostPciComplicationComparator.compare(pre(), post(view = "RAO-CAU"))
                .issues.contains(PrePostComparisonIssue.DIFFERENT_VIEW)
        )
        assertTrue(
            PrePostPciComplicationComparator.compare(pre(), post(segment = "RCA-2"))
                .issues.contains(PrePostComparisonIssue.DIFFERENT_VESSEL_SEGMENT)
        )
    }

    @Test
    fun refusesInvalidTimeOrderAndUnusableImages() {
        assertTrue(
            PrePostPciComplicationComparator.compare(pre(time = 2_000L), post(time = 1_000L))
                .issues.contains(PrePostComparisonIssue.INVALID_ACQUISITION_ORDER)
        )
        assertTrue(
            PrePostPciComplicationComparator.compare(pre(), post(usable = false))
                .issues.contains(PrePostComparisonIssue.UNUSABLE_IMAGE_QUALITY)
        )
    }

    @Test
    fun requiresReviewedImagesAndVisiblePostProcedureEvidence() {
        assertTrue(
            PrePostPciComplicationComparator.compare(pre(reviewer = ""), post())
                .issues.contains(PrePostComparisonIssue.BASELINE_NOT_REVIEWED)
        )
        assertTrue(
            PrePostPciComplicationComparator.compare(pre(), post(reviewer = ""))
                .issues.contains(PrePostComparisonIssue.POST_IMAGE_NOT_REVIEWED)
        )
        assertTrue(
            PrePostPciComplicationComparator.compare(pre(), post(visual = false))
                .issues.contains(PrePostComparisonIssue.POST_FINDING_LACKS_VISUAL_EVIDENCE)
        )
    }

    @Test
    fun requiresTypedFindingCategoryForPostProcedureCandidate() {
        val result = PrePostPciComplicationComparator.compare(
            pre(), post(findingType = null)
        )
        assertEquals(PrePostComparisonGate.INDETERMINATE, result.gate)
        assertTrue(result.issues.contains(PrePostComparisonIssue.POST_FINDING_TYPE_MISSING))
    }

    @Test
    fun returnsTheReviewedFindingCategory() {
        val result = PrePostPciComplicationComparator.compare(
            pre(), post(findingType = CoronaryComplicationType.DISSECTION)
        )
        assertEquals(CoronaryComplicationType.DISSECTION, result.findingType)
    }

    @Test
    fun rejectsMissingObservation() {
        val result = PrePostPciComplicationComparator.compare(pre(), null)
        assertEquals(PrePostComparisonGate.INVALID_COMPARISON, result.gate)
        assertTrue(result.issues.contains(PrePostComparisonIssue.MISSING_OBSERVATION))
    }
}
