package com.coronaryai.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VesselMeasurementTest {
    private val calibration = FrameCalibration(
        frameId = "frame-001",
        calibration = CatheterCalibration.calculate(CatheterFrench.F6, 40.0)!!,
        imageGeometryConfirmed = true
    )

    @Test fun sameFrameWithAcceptedQualityReturnsEstimatedMillimeters() {
        val result = VesselMeasurementCalculator.calculate(
            60.0, "frame-001", calibration, ImageQuality.ACCEPTABLE
        )
        assertEquals(MeasurementStatus.ESTIMATED, result.status)
        assertEquals(3.0, result.diameterMm!!, 1e-9)
        assertNull(result.rejection)
    }

    @Test fun differentFrameIsNotReportable() {
        val result = VesselMeasurementCalculator.calculate(
            60.0, "frame-002", calibration, ImageQuality.ACCEPTABLE
        )
        assertEquals(MeasurementStatus.NOT_REPORTABLE, result.status)
        assertEquals(MeasurementRejection.DIFFERENT_FRAME, result.rejection)
        assertNull(result.diameterMm)
    }

    @Test fun poorImageQualityIsNotReportable() {
        val result = VesselMeasurementCalculator.calculate(
            60.0, "frame-001", calibration, ImageQuality.MOTION_OR_BLUR
        )
        assertEquals(MeasurementRejection.IMAGE_QUALITY_UNACCEPTABLE, result.rejection)
        assertNull(result.diameterMm)
    }

    @Test fun unconfirmedGeometryIsNotReportable() {
        val result = VesselMeasurementCalculator.calculate(
            60.0, "frame-001", calibration.copy(imageGeometryConfirmed = false),
            ImageQuality.ACCEPTABLE
        )
        assertEquals(MeasurementRejection.GEOMETRY_NOT_CONFIRMED, result.rejection)
        assertNull(result.diameterMm)
    }

    @Test fun invalidPixelDiameterIsNotReportable() {
        listOf(0.0, -1.0, Double.NaN, Double.POSITIVE_INFINITY).forEach { px ->
            val result = VesselMeasurementCalculator.calculate(
                px, "frame-001", calibration, ImageQuality.ACCEPTABLE
            )
            assertEquals(MeasurementRejection.INVALID_PIXEL_DIAMETER, result.rejection)
            assertNull(result.diameterMm)
        }
    }

    @Test fun unknownImageQualityIsNotReportable() {
        val result = VesselMeasurementCalculator.calculate(
            60.0, "frame-001", calibration, ImageQuality.UNKNOWN
        )
        assertEquals(MeasurementStatus.NOT_REPORTABLE, result.status)
        assertNull(result.diameterMm)
    }
}
