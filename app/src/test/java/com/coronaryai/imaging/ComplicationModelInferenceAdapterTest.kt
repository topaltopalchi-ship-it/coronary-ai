package com.coronaryai.imaging

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ComplicationModelInferenceAdapterTest {
    private val labels = listOf(
        ComplicationModelLabel.DISSECTION,
        ComplicationModelLabel.PERFORATION,
        ComplicationModelLabel.MYOCARDIAL_BRIDGE
    )
    private val thresholds = labels.map {
        ComplicationProbabilityThreshold(
            it, 0.7, "model-a", "1.0", "cal-a", "locked-test-a"
        )
    }

    private fun inference(
        values: FloatArray,
        shape: List<Int> = listOf(1, 3),
        status: LocalInferenceStatus = LocalInferenceStatus.OUTPUT_AVAILABLE
    ) = LocalInferenceResult(
        status = status,
        modelId = "model-a",
        modelVersion = "1.0",
        outputShape = shape,
        outputTensor = values,
        provenance = FrameProvenance(
            sourceId = "still-1",
            frameIndex = 0,
            timestampMillis = null,
            sourceKind = "LOCAL_FILE",
            originalWidth = 640,
            originalHeight = 480,
            rotationDegrees = 0
        )
    )

    @Test
    fun mapsExplicitChannelsAndFlagsCalibratedProbability() {
        val result = ComplicationModelInferenceAdapter.assess(
            inference(floatArrayOf(0.9f, 0.1f, 0.2f)),
            ComplicationTensorSemantics.PROBABILITIES,
            labels,
            thresholds
        )
        assertEquals(ComplicationInferenceStatus.REVIEW_FLAGS_AVAILABLE, result.status)
        assertEquals(listOf(ComplicationModelLabel.DISSECTION),
            result.assessment?.flags?.map { it.label })
        assertFalse(result.clinicalDiagnosisEstablished)
    }

    @Test
    fun appliesIndependentSigmoidToLogits() {
        val result = ComplicationModelInferenceAdapter.assess(
            inference(floatArrayOf(4f, -4f, 0f)),
            ComplicationTensorSemantics.INDEPENDENT_LOGITS,
            labels,
            thresholds
        )
        assertEquals(ComplicationInferenceStatus.REVIEW_FLAGS_AVAILABLE, result.status)
        assertTrue((result.assessment?.flags?.single()?.probability ?: 0.0) > 0.9)
    }

    @Test
    fun rejectsProbabilityTensorOutsideZeroToOne() {
        val result = ComplicationModelInferenceAdapter.assess(
            inference(floatArrayOf(2f, 0.1f, 0.2f)),
            ComplicationTensorSemantics.PROBABILITIES,
            labels,
            thresholds
        )
        assertEquals(ComplicationInferenceStatus.INVALID_MODEL_OUTPUT, result.status)
    }

    @Test
    fun rejectsWrongShapeAndAmbiguousChannelOrder() {
        val wrongShape = ComplicationModelInferenceAdapter.assess(
            inference(floatArrayOf(0.9f, 0.1f, 0.2f), shape = listOf(1, 1, 3)),
            ComplicationTensorSemantics.PROBABILITIES,
            labels,
            thresholds
        )
        val wrongOrder = ComplicationModelInferenceAdapter.assess(
            inference(floatArrayOf(0.9f, 0.1f, 0.2f)),
            ComplicationTensorSemantics.PROBABILITIES,
            labels.distinct().dropLast(1),
            thresholds
        )
        assertEquals(ComplicationInferenceStatus.INVALID_MODEL_OUTPUT, wrongShape.status)
        assertEquals(ComplicationInferenceStatus.INVALID_MODEL_OUTPUT, wrongOrder.status)
    }

    @Test
    fun doesNotConvertMissingModelIntoNegativeFinding() {
        val result = ComplicationModelInferenceAdapter.assess(
            inference(floatArrayOf(), status = LocalInferenceStatus.MODEL_NOT_LOADED),
            ComplicationTensorSemantics.PROBABILITIES,
            labels,
            thresholds
        )
        assertEquals(ComplicationInferenceStatus.MODEL_NOT_READY, result.status)
        assertTrue(result.assessment == null)
    }
}
