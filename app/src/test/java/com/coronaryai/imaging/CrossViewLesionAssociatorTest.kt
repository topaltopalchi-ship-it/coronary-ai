package com.coronaryai.imaging

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class CrossViewLesionAssociatorTest {
    private fun observation(
        id: String,
        view: String,
        vessel: String? = "LAD",
        segment: String? = "mid-LAD",
        confidence: Double = 0.95,
        calibration: GeometryCalibrationStatus = GeometryCalibrationStatus.VERIFIED,
        usable: Boolean = true,
        validated: Boolean = true
    ) = LesionCandidateObservation(
        observationId = id,
        sourceId = "cine-1",
        frameIndex = if (id == "a") 10 else 20,
        viewIdentifier = view,
        vesselCandidate = vessel,
        segmentCandidate = segment,
        confidence = confidence,
        geometryCalibration = calibration,
        qualityUsable = usable,
        anatomyEvidenceValidated = validated
    )

    @Test fun matchingEvidenceOnlyPassesToSpecialistReview() {
        val result = CrossViewLesionAssociator.assess(
            observation("a", "LAO"),
            observation("b", "RAO")
        )
        assertEquals(
            CrossViewAssociationStatus.ELIGIBLE_FOR_SPECIALIST_REVIEW,
            result.status
        )
        assertFalse(result.automaticMergeAllowed)
    }

    @Test fun sameViewRemainsUnresolved() {
        val result = CrossViewLesionAssociator.assess(
            observation("a", "LAO"),
            observation("b", "LAO")
        )
        assertEquals(CrossViewAssociationReason.SAME_VIEW_ONLY, result.reason)
    }

    @Test fun anatomyDisagreementRemainsUnresolved() {
        val result = CrossViewLesionAssociator.assess(
            observation("a", "LAO"),
            observation("b", "RAO", vessel = "LCX")
        )
        assertEquals(CrossViewAssociationReason.ANATOMY_DISAGREEMENT, result.reason)
    }

    @Test fun unverifiedGeometryRemainsUnresolved() {
        val result = CrossViewLesionAssociator.assess(
            observation("a", "LAO", calibration = GeometryCalibrationStatus.UNVERIFIED),
            observation("b", "RAO")
        )
        assertEquals(CrossViewAssociationReason.GEOMETRY_NOT_VERIFIED, result.reason)
    }

    @Test fun unusableFrameRemainsUnresolved() {
        val result = CrossViewLesionAssociator.assess(
            observation("a", "LAO", usable = false),
            observation("b", "RAO")
        )
        assertEquals(CrossViewAssociationReason.UNUSABLE_IMAGE_QUALITY, result.reason)
    }

    @Test fun unvalidatedAnatomyModelCannotPassGate() {
        val result = CrossViewLesionAssociator.assess(
            observation("a", "LAO", validated = false),
            observation("b", "RAO")
        )
        assertEquals(
            CrossViewAssociationReason.UNVALIDATED_ANATOMY_EVIDENCE,
            result.reason
        )
    }
}
