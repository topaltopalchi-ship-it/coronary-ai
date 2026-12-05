package com.coronaryai.imaging

import org.junit.Assert.*
import org.junit.Test

class MetricCalibrationTest {
    private fun calibration(
        review: MetricCalibrationReview = MetricCalibrationReview.APPROVED,
        samePlane: Boolean = true,
        evidence: String? = "reference-object-measurement",
        reviewer: String? = "specialist-review"
    ) = MetricCalibration(
        calibrationId = "cal-001",
        sourceFrameId = "frame-17",
        imageWidth = 1000,
        imageHeight = 800,
        millimetersPerPixelX = 0.05,
        millimetersPerPixelY = 0.10,
        method = MetricCalibrationMethod.SAME_PLANE_REFERENCE_OBJECT,
        review = review,
        evidenceReference = evidence,
        reviewerReference = reviewer,
        vesselPlaneMatchConfirmed = samePlane,
        localRegionDescription = "local region around calibration reference",
        uncertaintyPercent = 2.5
    )

    @Test fun convertsAnisotropicPixelDistanceToMillimeters() {
        val result = calibration().measureDistance(10.0, 20.0, 50.0, 60.0)!!
        assertEquals(kotlin.math.sqrt(20.0), result.valueMillimeters, 1e-9)
        assertEquals("cal-001", result.calibrationId)
        assertEquals("frame-17", result.sourceFrameId)
        assertEquals(2.5, result.uncertaintyPercent!!, 0.0)
        assertTrue(result.researchOnly)
    }

    @Test fun pendingOrRejectedCalibrationCannotProduceMillimeters() {
        assertNull(calibration(review = MetricCalibrationReview.PENDING)
            .measureDistance(10.0, 10.0, 20.0, 20.0))
        assertNull(calibration(review = MetricCalibrationReview.REJECTED)
            .measureDistance(10.0, 10.0, 20.0, 20.0))
    }

    @Test fun mismatchedVesselPlaneFailsClosed() {
        assertFalse(calibration(samePlane = false).isUsableForResearchMeasurement)
        assertNull(calibration(samePlane = false).measureDistance(10.0, 10.0, 20.0, 20.0))
    }

    @Test fun missingEvidenceOrReviewerFailsClosed() {
        assertNull(calibration(evidence = null).measureDistance(10.0, 10.0, 20.0, 20.0))
        assertNull(calibration(reviewer = " ").measureDistance(10.0, 10.0, 20.0, 20.0))
    }

    @Test fun pointsOutsideFrameOrNonFinitePointsAreRejected() {
        assertNull(calibration().measureDistance(-1.0, 10.0, 20.0, 20.0))
        assertNull(calibration().measureDistance(10.0, 10.0, Double.NaN, 20.0))
    }

    @Test fun invalidScaleAndUncertaintyAreRejected() {
        assertTrue(runCatching { calibration().copy(millimetersPerPixelX = 0.0) }.isFailure)
        assertTrue(runCatching { calibration().copy(uncertaintyPercent = Double.NaN) }.isFailure)
    }
}
