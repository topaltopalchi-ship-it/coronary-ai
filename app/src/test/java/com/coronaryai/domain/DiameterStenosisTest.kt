package com.coronaryai.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DiameterStenosisTest {
    private fun measurement(frame: String, diameter: Double?, status: MeasurementStatus = MeasurementStatus.ESTIMATED) =
        VesselMeasurement(frame, diameter, status)

    @Test
    fun calculatesDiameterStenosisWithoutClinicalClassification() {
        val result = DiameterStenosisCalculator.calculate(
            measurement("frame-1", 3.0),
            measurement("frame-1", 1.5)
        )
        assertEquals(MeasurementStatus.ESTIMATED, result.status)
        assertEquals(50.0, result.percentage!!, 1e-9)
        assertNull(result.rejection)
    }

    @Test
    fun equalDiametersReturnZeroPercent() {
        val result = DiameterStenosisCalculator.calculate(
            measurement("frame-1", 2.0),
            measurement("frame-1", 2.0)
        )
        assertEquals(0.0, result.percentage!!, 1e-9)
    }

    @Test
    fun rejectsMeasurementsFromDifferentFrames() {
        val result = DiameterStenosisCalculator.calculate(
            measurement("frame-1", 3.0),
            measurement("frame-2", 1.5)
        )
        assertEquals(DiameterStenosisRejection.DIFFERENT_FRAME, result.rejection)
        assertNull(result.percentage)
    }

    @Test
    fun rejectsUnreportableInputs() {
        val invalidReference = DiameterStenosisCalculator.calculate(
            measurement("frame-1", null, MeasurementStatus.NOT_REPORTABLE),
            measurement("frame-1", 1.0)
        )
        assertEquals(DiameterStenosisRejection.REFERENCE_NOT_ESTIMATED, invalidReference.rejection)

        val invalidLumen = DiameterStenosisCalculator.calculate(
            measurement("frame-1", 3.0),
            measurement("frame-1", null, MeasurementStatus.NOT_REPORTABLE)
        )
        assertEquals(DiameterStenosisRejection.MINIMUM_LUMEN_NOT_ESTIMATED, invalidLumen.rejection)
    }

    @Test
    fun rejectsNonPositiveAndNonFiniteDiameters() {
        listOf(0.0, -1.0, Double.NaN, Double.POSITIVE_INFINITY).forEach { invalid ->
            val result = DiameterStenosisCalculator.calculate(
                measurement("frame-1", 3.0),
                measurement("frame-1", invalid)
            )
            assertEquals(DiameterStenosisRejection.INVALID_MINIMUM_LUMEN_DIAMETER, result.rejection)
            assertNull(result.percentage)
        }
    }

    @Test
    fun rejectsBlankFrameIdentifiers() {
        val result = DiameterStenosisCalculator.calculate(
            measurement("", 3.0),
            measurement("", 1.5)
        )
        assertEquals(DiameterStenosisRejection.DIFFERENT_FRAME, result.rejection)
        assertNull(result.percentage)
    }

    @Test
    fun rejectsInvalidReferenceDiameter() {
        listOf(0.0, -1.0, Double.NaN, Double.POSITIVE_INFINITY).forEach { invalid ->
            val result = DiameterStenosisCalculator.calculate(
                measurement("frame-1", invalid),
                measurement("frame-1", 1.0)
            )
            assertEquals(DiameterStenosisRejection.INVALID_REFERENCE_DIAMETER, result.rejection)
            assertNull(result.percentage)
        }
    }

    @Test
    fun rejectsLumenLargerThanReference() {
        val result = DiameterStenosisCalculator.calculate(
            measurement("frame-1", 2.0),
            measurement("frame-1", 2.1)
        )
        assertEquals(DiameterStenosisRejection.LUMEN_EXCEEDS_REFERENCE, result.rejection)
        assertNull(result.percentage)
    }
}
