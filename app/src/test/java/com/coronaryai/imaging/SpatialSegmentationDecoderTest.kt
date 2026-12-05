package com.coronaryai.imaging

import org.junit.Assert.*
import org.junit.Test

class SpatialSegmentationDecoderTest {
    private val provenance = FrameProvenance(
        sourceId = "synthetic-test",
        frameIndex = 7,
        timestampMillis = 1400,
        sourceKind = "LOCAL_TEST",
        originalWidth = 640,
        originalHeight = 480,
        rotationDegrees = 0
    )

    private fun result(
        shape: List<Int> = listOf(1, 2, 2, 3),
        values: FloatArray = floatArrayOf(
            0.1f, 0.8f, 0.1f,
            0.7f, 0.2f, 0.1f,
            0.1f, 0.2f, 0.7f,
            0.3f, 0.4f, 0.3f
        ),
        status: LocalInferenceStatus = LocalInferenceStatus.OUTPUT_AVAILABLE
    ) = LocalInferenceResult(
        status = status,
        modelId = "synthetic-segmentation",
        modelVersion = "test",
        outputShape = shape,
        outputTensor = values,
        provenance = provenance
    )

    @Test
    fun decodesGenericPerPixelArgmaxAndPreservesProvenance() {
        val decoded = SpatialSegmentationDecoder.decode(result())
        assertTrue(decoded is SegmentationDecodeResult.Decoded)
        val mask = (decoded as SegmentationDecodeResult.Decoded).mask
        assertEquals(2, mask.width)
        assertEquals(2, mask.height)
        assertEquals(3, mask.classCount)
        assertArrayEquals(intArrayOf(1, 0, 2, 1), mask.classIndexByPixel)
        assertEquals(provenance, mask.provenance)
    }

    @Test
    fun supportsRawLogitsWithoutAssumingProbabilitySemantics() {
        val decoded = SpatialSegmentationDecoder.decode(
            result(values = floatArrayOf(-2f, 4f, 1f, 9f, 2f, -1f, 0f, 0.5f, 3f, 1f, 2f, 0f))
        )
        assertTrue(decoded is SegmentationDecodeResult.Decoded)
        assertArrayEquals(
            intArrayOf(1, 0, 2, 1),
            (decoded as SegmentationDecodeResult.Decoded).mask.classIndexByPixel
        )
    }

    @Test
    fun rejectsNonSpatialOutput() {
        assertTrue(
            SpatialSegmentationDecoder.decode(
                result(shape = listOf(1, 3), values = floatArrayOf(0.1f, 0.2f, 0.7f))
            ) is SegmentationDecodeResult.Rejected
        )
    }

    @Test
    fun rejectsMismatchedTensorLength() {
        assertTrue(
            SpatialSegmentationDecoder.decode(
                result(values = floatArrayOf(0.1f, 0.2f))
            ) is SegmentationDecodeResult.Rejected
        )
    }

    @Test
    fun rejectsNonFiniteValues() {
        val values = FloatArray(12) { 0.2f }
        values[4] = Float.NaN
        assertTrue(
            SpatialSegmentationDecoder.decode(result(values = values)) is
                SegmentationDecodeResult.Rejected
        )
    }

    @Test
    fun rejectsUnavailableInference() {
        assertTrue(
            SpatialSegmentationDecoder.decode(
                result(status = LocalInferenceStatus.MODEL_NOT_LOADED)
            ) is SegmentationDecodeResult.Rejected
        )
    }

    @Test
    fun validatesMaskCoordinateBounds() {
        val decoded = SpatialSegmentationDecoder.decode(result()) as
            SegmentationDecodeResult.Decoded
        assertEquals(2, decoded.mask.classAt(0, 1))
        try {
            decoded.mask.classAt(2, 0)
            fail("Expected coordinate bounds check")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }
    }
}
