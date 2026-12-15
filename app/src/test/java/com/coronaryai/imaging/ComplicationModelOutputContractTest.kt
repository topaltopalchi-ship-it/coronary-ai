package com.coronaryai.imaging

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ComplicationModelOutputContractTest {

    private val modelId = "coronary-complication-multilabel"
    private val version = "0.1.0"

    private fun probabilities(
        dissection: Double = 0.8,
        perforation: Double = 0.1,
        bridge: Double = 0.2
    ) = listOf(
        ComplicationClassProbability(ComplicationModelLabel.DISSECTION, dissection),
        ComplicationClassProbability(ComplicationModelLabel.PERFORATION, perforation),
        ComplicationClassProbability(ComplicationModelLabel.MYOCARDIAL_BRIDGE, bridge)
    )

    private fun thresholds() = ComplicationModelLabel.entries.map {
        ComplicationProbabilityThreshold(
            label = it,
            threshold = 0.7,
            modelId = modelId,
            modelVersion = version,
            calibrationId = "calibration-A",
            validationCohortId = "locked-test-A"
        )
    }

    @Test
    fun flagsOnlyClassesMeetingTheirBoundCalibratedThreshold() {
        val result = ComplicationModelOutputContract.assess(
            modelId, version, probabilities(), thresholds()
        )
        assertEquals(ComplicationModelOutputStatus.REVIEW_FLAGS_AVAILABLE, result.status)
        assertEquals(listOf(ComplicationModelLabel.DISSECTION), result.flags.map { it.label })
        assertTrue(result.researchOnly)
        assertFalse(result.clinicalDiagnosisEstablished)
        assertFalse(result.negativeFindingEstablished)
        assertFalse(result.localizationEstablished)
    }

    @Test
    fun noFlagIsNotReportedAsAnAbsentFinding() {
        val result = ComplicationModelOutputContract.assess(
            modelId, version, probabilities(0.1, 0.2, 0.3), thresholds()
        )
        assertEquals(ComplicationModelOutputStatus.NO_REVIEW_FLAGS_ABOVE_THRESHOLD, result.status)
        assertTrue(result.flags.isEmpty())
        assertFalse(result.negativeFindingEstablished)
    }

    @Test
    fun rejectsMissingDuplicateOrOutOfRangeScores() {
        val missing = probabilities().dropLast(1)
        val duplicate = probabilities() + probabilities().first()
        val invalid = probabilities(dissection = Double.NaN)

        listOf(missing, duplicate, invalid).forEach { values ->
            val result = ComplicationModelOutputContract.assess(
                modelId, version, values, thresholds()
            )
            assertEquals(ComplicationModelOutputStatus.INVALID_OUTPUT, result.status)
        }
    }

    @Test
    fun rejectsThresholdsFromAnotherModelOrUncalibratedCohort() {
        val wrongModel = thresholds().map {
            it.copy(modelId = "different-model")
        }
        val missingCalibration = thresholds().map {
            it.copy(calibrationId = "")
        }
        listOf(wrongModel, missingCalibration).forEach { values ->
            val result = ComplicationModelOutputContract.assess(
                modelId, version, probabilities(), values
            )
            assertEquals(ComplicationModelOutputStatus.INVALID_OUTPUT, result.status)
        }
    }

    @Test
    fun rejectsMixedCalibrationCohorts() {
        val mixed = thresholds().mapIndexed { index, item ->
            if (index == 0) item.copy(validationCohortId = "other-cohort") else item
        }
        val result = ComplicationModelOutputContract.assess(
            modelId, version, probabilities(), mixed
        )
        assertEquals(ComplicationModelOutputStatus.INVALID_OUTPUT, result.status)
    }
}
