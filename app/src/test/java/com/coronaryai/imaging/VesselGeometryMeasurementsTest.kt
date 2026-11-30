package com.coronaryai.imaging

import org.junit.Assert.*
import org.junit.Test

class VesselGeometryMeasurementsTest {
    private val calibration = MetricCalibration(
        calibrationId = "cal-geometry",
        sourceFrameId = "frame-geometry",
        imageWidth = 1000,
        imageHeight = 800,
        millimetersPerPixelX = 0.1,
        millimetersPerPixelY = 0.1,
        method = MetricCalibrationMethod.SAME_PLANE_REFERENCE_OBJECT,
        review = MetricCalibrationReview.APPROVED,
        evidenceReference = "calibration-evidence",
        reviewerReference = "reviewer",
        vesselPlaneMatchConfirmed = true,
        localRegionDescription = "same local vessel plane",
        uncertaintyPercent = 1.0
    )

    @Test fun computesReferenceMinimumLumenStenosisAndCenterlineLength() {
        val result = VesselGeometryMeasurements.calculate(
            VesselGeometryInput(
                calibration = calibration,
                referenceDiameterPairs = listOf(
                    VesselEdgePair(10.0, 50.0, 50.0, 50.0, centerlineIndex = 0),
                    VesselEdgePair(10.0, 80.0, 50.0, 80.0, centerlineIndex = 1)
                ),
                lesionLumenDiameterPairs = listOf(
                    VesselEdgePair(10.0, 100.0, 30.0, 100.0, centerlineIndex = 2),
                    VesselEdgePair(10.0, 120.0, 20.0, 120.0, centerlineIndex = 2)
                ),
                lesionCenterline = listOf(
                    VesselCenterlinePoint(30.0, 50.0),
                    VesselCenterlinePoint(30.0, 80.0),
                    VesselCenterlinePoint(30.0, 120.0)
                )
            )
        )!!

        assertEquals(4.0, result.referenceDiameterMillimeters, 1e-9)
        assertEquals(1.0, result.minimumLumenDiameterMillimeters, 1e-9)
        assertEquals(75.0, result.diameterStenosisPercent, 1e-9)
        assertEquals(7.0, result.lesionLengthMillimeters, 1e-9)
        assertTrue(result.researchOnly)
    }

    @Test fun requiresAtLeastTwoReferenceSectionsAndReviewedCenterline() {
        val result = VesselGeometryMeasurements.calculate(
            VesselGeometryInput(
                calibration,
                listOf(VesselEdgePair(20.0, 10.0, 20.0, 50.0, centerlineIndex = 0),
                    VesselEdgePair(30.0, 10.0, 30.0, 50.0, centerlineIndex = 1)),
                listOf(VesselEdgePair(40.0, 10.0, 40.0, 30.0, centerlineIndex = 1)),
                listOf(VesselCenterlinePoint(10.0, 30.0), VesselCenterlinePoint(20.0, 30.0))
            )
        )
        assertNull(result)
    }

    @Test fun rejectsLumenDiameterLargerThanReference() {
        val result = VesselGeometryMeasurements.calculate(
            VesselGeometryInput(
                calibration,
                listOf(
                    VesselEdgePair(20.0, 10.0, 20.0, 30.0, centerlineIndex = 0),
                    VesselEdgePair(30.0, 10.0, 30.0, 30.0, centerlineIndex = 1)
                ),
                listOf(VesselEdgePair(40.0, 10.0, 40.0, 40.0, centerlineIndex = 1)),
                listOf(VesselCenterlinePoint(10.0, 20.0), VesselCenterlinePoint(30.0, 20.0))
            )
        )
        assertNull(result)
    }


    @Test fun rejectsDiameterNotPerpendicularToLocalCenterline() {
        val result = VesselGeometryMeasurements.calculate(
            VesselGeometryInput(
                calibration,
                listOf(
                    VesselEdgePair(10.0, 10.0, 50.0, 10.0, centerlineIndex = 0),
                    VesselEdgePair(10.0, 20.0, 50.0, 20.0, centerlineIndex = 1)
                ),
                listOf(VesselEdgePair(10.0, 30.0, 30.0, 30.0, centerlineIndex = 1)),
                listOf(VesselCenterlinePoint(10.0, 10.0), VesselCenterlinePoint(50.0, 10.0))
            )
        )
        assertNull(result)
    }

    @Test fun rejectsCrossSectionWithoutCenterlineAssociation() {
        val result = VesselGeometryMeasurements.calculate(
            VesselGeometryInput(
                calibration,
                listOf(
                    VesselEdgePair(10.0, 50.0, 50.0, 50.0, centerlineIndex = 0),
                    VesselEdgePair(10.0, 80.0, 50.0, 80.0, centerlineIndex = 1)
                ),
                listOf(VesselEdgePair(10.0, 100.0, 30.0, 100.0)),
                listOf(VesselCenterlinePoint(30.0, 50.0), VesselCenterlinePoint(30.0, 80.0),
                    VesselCenterlinePoint(30.0, 120.0))
            )
        )
        assertNull(result)
    }

    @Test fun unusableCalibrationCannotProduceGeometry() {
        val pending = calibration.copy(review = MetricCalibrationReview.PENDING)
        val result = VesselGeometryMeasurements.calculate(
            VesselGeometryInput(
                pending,
                listOf(
                    VesselEdgePair(20.0, 10.0, 20.0, 50.0, centerlineIndex = 0),
                    VesselEdgePair(30.0, 10.0, 30.0, 50.0, centerlineIndex = 1)
                ),
                listOf(VesselEdgePair(40.0, 10.0, 40.0, 30.0, centerlineIndex = 1)),
                listOf(VesselCenterlinePoint(10.0, 20.0), VesselCenterlinePoint(20.0, 20.0))
            )
        )
        assertNull(result)
    }
}
