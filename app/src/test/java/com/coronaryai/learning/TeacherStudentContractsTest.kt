package com.coronaryai.learning

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TeacherStudentContractsTest {
    private val digest = "a".repeat(64)

    private fun prediction() = TeacherPrediction(
        candidateId = "candidate-001",
        task = CoronaryTeacherTask.VESSEL_SEGMENTATION,
        modelId = "research-coronary-teacher",
        modelVersion = "0.1.0",
        sourceFrameSha256 = digest,
        sourceWidth = 1024,
        sourceHeight = 768,
        confidence = 0.91,
        regions = listOf(
            TeacherRegion("VESSEL_LUMEN", listOf(NormalizedImagePoint(0.1, 0.2), NormalizedImagePoint(0.4, 0.2), NormalizedImagePoint(0.4, 0.7), NormalizedImagePoint(0.1, 0.7)))
        ),
        createdAtEpochMillis = 1_800_000_000_000L
    )

    private fun acceptedReview() = TeacherReviewRecord(
        prediction = prediction(),
        status = TeacherReviewStatus.ACCEPTED,
        reviewerId = "reviewer-01",
        reviewerRole = ReviewerRole.QUALIFIED_CLINICIAN,
        reviewedAtEpochMillis = 1_800_000_000_100L,
        deidentified = true,
        researchUseAuthorized = true
    )

    @Test
    fun eligibleOnlyAfterQualifiedReviewAndPrivacyAuthorization() {
        val result = TeacherTrainingEligibility.evaluate(acceptedReview(), digest, 1024, 768)
        assertTrue(result.eligible)
        assertTrue(result.reasons.isEmpty())
    }

    @Test
    fun pendingPredictionCannotEnterTrainingSet() {
        val result = TeacherTrainingEligibility.evaluate(
            acceptedReview().copy(status = TeacherReviewStatus.PENDING), digest, 1024, 768
        )
        assertFalse(result.eligible)
        assertTrue("review_not_accepted" in result.reasons)
    }

    @Test
    fun researchAnnotatorCannotApproveTrainingData() {
        val result = TeacherTrainingEligibility.evaluate(
            acceptedReview().copy(reviewerRole = ReviewerRole.RESEARCH_ANNOTATOR), digest, 1024, 768
        )
        assertFalse(result.eligible)
        assertTrue("qualified_clinician_review_required" in result.reasons)
    }

    @Test
    fun missingDeidentificationOrResearchAuthorizationBlocksTraining() {
        val result = TeacherTrainingEligibility.evaluate(
            acceptedReview().copy(deidentified = false, researchUseAuthorized = false), digest, 1024, 768
        )
        assertFalse(result.eligible)
        assertTrue("deidentification_not_confirmed" in result.reasons)
        assertTrue("research_use_not_authorized" in result.reasons)
    }

    @Test
    fun frameMismatchBlocksTraining() {
        val result = TeacherTrainingEligibility.evaluate(acceptedReview(), "b".repeat(64), 1024, 768)
        assertFalse(result.eligible)
        assertTrue("frame_digest_mismatch" in result.reasons)
    }

    @Test
    fun editedReviewRequiresCorrectedPrediction() {
        val result = TeacherTrainingEligibility.evaluate(
            acceptedReview().copy(status = TeacherReviewStatus.EDITED),
            digest, 1024, 768
        )
        assertFalse(result.eligible)
        assertTrue("edited_review_requires_corrected_prediction" in result.reasons)
    }

    @Test
    fun correctedPredictionMustPreserveOriginalFrameAndModelProvenance() {
        val changed = prediction().copy(modelVersion = "different-model-version")
        val result = TeacherTrainingEligibility.evaluate(
            acceptedReview().copy(
                status = TeacherReviewStatus.EDITED,
                correctedPrediction = changed
            ),
            digest, 1024, 768
        )
        assertFalse(result.eligible)
        assertTrue("correction_provenance_mismatch" in result.reasons)
    }

    @Test
    fun validClinicianEditedPredictionCanBecomeTrainingEligible() {
        val corrected = prediction().copy(
            regions = listOf(
                TeacherRegion("VESSEL_LUMEN", listOf(NormalizedImagePoint(0.12, 0.2), NormalizedImagePoint(0.42, 0.2), NormalizedImagePoint(0.42, 0.7), NormalizedImagePoint(0.12, 0.7)))
            )
        )
        val result = TeacherTrainingEligibility.evaluate(
            acceptedReview().copy(
                status = TeacherReviewStatus.EDITED,
                correctedPrediction = corrected
            ),
            digest, 1024, 768
        )
        assertTrue(result.eligible)
    }

    @Test
    fun invalidNormalizedCoordinatesBlockTraining() {
        val invalid = prediction().copy(
            regions = listOf(TeacherRegion("VESSEL_LUMEN", listOf(NormalizedImagePoint(1.2, 0.5), NormalizedImagePoint(0.2, 0.4), NormalizedImagePoint(0.2, 0.6))))
        )
        val result = TeacherTrainingEligibility.evaluate(
            acceptedReview().copy(prediction = invalid), digest, 1024, 768
        )
        assertFalse(result.eligible)
        assertTrue("region_0_coordinate_out_of_bounds" in result.reasons)
    } 
    @Test
    fun vesselSegmentationRejectsBranchNamesAsPixelClassLabels() {
        val invalid = prediction().copy(
            regions = listOf(
                TeacherRegion("LAD", listOf(
                    NormalizedImagePoint(0.1, 0.2),
                    NormalizedImagePoint(0.4, 0.2),
                    NormalizedImagePoint(0.4, 0.7)
                ))
            )
        )
        val result = TeacherTrainingEligibility.evaluate(
            acceptedReview().copy(prediction = invalid), digest, 1024, 768
        )
        assertFalse(result.eligible)
        assertTrue("region_0_unknown_segmentation_label" in result.reasons)
    }

    @Test
    fun segmentationPolylinesAreNotAcceptedAsPixelMasks() {
        val invalid = prediction().copy(
            regions = listOf(
                TeacherRegion(
                    "VESSEL_LUMEN",
                    listOf(NormalizedImagePoint(0.1, 0.2), NormalizedImagePoint(0.8, 0.7)),
                    TeacherRegionGeometry.POLYLINE
                )
            )
        )
        val result = TeacherTrainingEligibility.evaluate(
            acceptedReview().copy(prediction = invalid), digest, 1024, 768
        )
        assertFalse(result.eligible)
        assertTrue("region_0_segmentation_requires_polygon" in result.reasons)
    }

}
