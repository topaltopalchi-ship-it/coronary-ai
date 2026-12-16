package com.coronaryai.imaging

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CoronaryMultiViewResearchCaseTest {
    private fun view(
        imageId: String,
        plane: CoronaryProjectionPlane,
        tilt: CoronaryProjectionTilt
    ) = CoronaryViewMetadata(
        imageId = imageId,
        caseId = "research-case-001",
        injectionSessionId = "injection-001",
        projectionPlane = plane,
        projectionTilt = tilt
    )

    @Test
    fun acceptsTwoDistinctViewsFromSameInjectionSession() {
        val researchCase = CoronaryMultiViewResearchCase.from(
            listOf(
                view("view-1", CoronaryProjectionPlane.RAO, CoronaryProjectionTilt.CAUDAL),
                view("view-2", CoronaryProjectionPlane.AP, CoronaryProjectionTilt.CRANIAL)
            )
        )

        val result = researchCase.validateForMultiViewComparison()
        assertTrue(result is MultiViewCaseValidation.Accepted)
        assertEquals(2, (result as MultiViewCaseValidation.Accepted).distinctProjectionCount)
        assertTrue(researchCase.researchOnly)
        assertTrue(!researchCase.clinicalUseAllowed)
    }

    @Test
    fun rejectsViewsFromDifferentInjectionSessions() {
        val first = view("view-1", CoronaryProjectionPlane.RAO, CoronaryProjectionTilt.CAUDAL)
        val second = view("view-2", CoronaryProjectionPlane.AP, CoronaryProjectionTilt.CRANIAL)
            .copy(injectionSessionId = "injection-002")
        val result = CoronaryMultiViewResearchCase.from(listOf(first, second))
            .validateForMultiViewComparison()

        assertTrue(result is MultiViewCaseValidation.Rejected)
    }

    @Test
    fun rejectsDuplicateImageIds() {
        val first = view("same-image", CoronaryProjectionPlane.RAO, CoronaryProjectionTilt.CAUDAL)
        val second = view("same-image", CoronaryProjectionPlane.AP, CoronaryProjectionTilt.CRANIAL)
        val result = CoronaryMultiViewResearchCase.from(listOf(first, second))
            .validateForMultiViewComparison()

        assertTrue(result is MultiViewCaseValidation.Rejected)
    }

    @Test
    fun expertConfirmedAnnotationRequiresReviewerId() {
        var rejected = false
        try {
            CoronaryMultiViewImageAnnotation(
                imageId = "view-1",
                structureLabel = "LAD",
                reviewStatus = AnatomyReviewStatus.EXPERT_CONFIRMED
            )
        } catch (_: IllegalArgumentException) {
            rejected = true
        }
        assertTrue(rejected)
    }
}
