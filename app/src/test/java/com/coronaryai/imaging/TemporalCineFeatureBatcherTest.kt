package com.coronaryai.imaging

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TemporalCineFeatureBatcherTest {

    private fun frame(
        index: Long,
        timestamp: Long = index * 40L,
        features: FloatArray = floatArrayOf(index.toFloat(), (index + 1).toFloat()),
        source: String = "source-1",
        view: String = "LAO-CRA"
    ) = TemporalFrameFeature(
        sourceId = source,
        viewIdentifier = view,
        frameIndex = index,
        timestampMillis = timestamp,
        features = features
    )

    @Test
    fun padsVariableLengthSequenceAndBuildsMaskAndElapsedTime() {
        val result = TemporalCineFeatureBatcher.create(
            frames = listOf(frame(0), frame(1), frame(2, timestamp = 120L)),
            maxFrames = 5
        )

        assertEquals(TemporalFeatureBatchStatus.READY, result.status)
        val batch = result.batch
        assertNotNull(batch)
        batch!!
        assertEquals(5, batch.maxFrames)
        assertEquals(2, batch.featureSize)
        assertEquals(3, batch.validFrameCount)
        assertArrayEquals(
            floatArrayOf(1f, 1f, 1f, 0f, 0f),
            batch.frameMask,
            0f
        )
        assertArrayEquals(
            floatArrayOf(0f, 0.33333334f, 1f, 0f, 0f),
            batch.normalizedElapsedTime,
            0.00001f
        )
        assertArrayEquals(
            floatArrayOf(0f, 1f, 1f, 2f, 2f, 3f, 0f, 0f, 0f, 0f),
            batch.features,
            0f
        )
    }

    @Test
    fun rejectsMixedSourcesAndViews() {
        val mixedSources = TemporalCineFeatureBatcher.create(
            listOf(frame(0), frame(1, source = "source-2")),
            maxFrames = 2
        )
        assertEquals(TemporalFeatureBatchStatus.INVALID_INPUT, mixedSources.status)

        val mixedViews = TemporalCineFeatureBatcher.create(
            listOf(frame(0), frame(1, view = "RAO-CAU")),
            maxFrames = 2
        )
        assertEquals(TemporalFeatureBatchStatus.INVALID_INPUT, mixedViews.status)
    }

    @Test
    fun rejectsDuplicateOrNonMonotonicMetadata() {
        val duplicateTimestamp = TemporalCineFeatureBatcher.create(
            listOf(frame(0, timestamp = 0L), frame(1, timestamp = 0L)),
            maxFrames = 2
        )
        assertEquals(TemporalFeatureBatchStatus.INVALID_INPUT, duplicateTimestamp.status)

        val outOfOrder = TemporalCineFeatureBatcher.create(
            listOf(frame(0, timestamp = 80L), frame(1, timestamp = 40L)),
            maxFrames = 2
        )
        assertEquals(TemporalFeatureBatchStatus.INVALID_INPUT, outOfOrder.status)

        val duplicateIndex = TemporalCineFeatureBatcher.create(
            listOf(frame(0), frame(0, timestamp = 40L)),
            maxFrames = 2
        )
        assertEquals(TemporalFeatureBatchStatus.INVALID_INPUT, duplicateIndex.status)
    }

    @Test
    fun rejectsInconsistentOrNonFiniteFeatureVectors() {
        val inconsistent = TemporalCineFeatureBatcher.create(
            listOf(frame(0), frame(1, features = floatArrayOf(1f))),
            maxFrames = 2
        )
        assertEquals(TemporalFeatureBatchStatus.INVALID_INPUT, inconsistent.status)

        val nonFinite = TemporalCineFeatureBatcher.create(
            listOf(frame(0), frame(1, features = floatArrayOf(Float.NaN, 1f))),
            maxFrames = 2
        )
        assertEquals(TemporalFeatureBatchStatus.INVALID_INPUT, nonFinite.status)
    }

    @Test
    fun rejectsOversizedSequencesInsteadOfSilentlyDroppingFrames() {
        val result = TemporalCineFeatureBatcher.create(
            listOf(frame(0), frame(1), frame(2)),
            maxFrames = 2
        )
        assertEquals(TemporalFeatureBatchStatus.INVALID_INPUT, result.status)
        assertTrue(result.issues.any { it.contains("exceeds maxFrames") })
    }

    @Test
    fun rejectsInvalidMaxFramesAndSingleFrameInput() {
        assertEquals(
            TemporalFeatureBatchStatus.INVALID_INPUT,
            TemporalCineFeatureBatcher.create(listOf(frame(0), frame(1)), maxFrames = 1).status
        )
        assertEquals(
            TemporalFeatureBatchStatus.INVALID_INPUT,
            TemporalCineFeatureBatcher.create(listOf(frame(0)), maxFrames = 2).status
        )
    }
}
