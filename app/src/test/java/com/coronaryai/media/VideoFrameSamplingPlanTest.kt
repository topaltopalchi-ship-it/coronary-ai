package com.coronaryai.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class VideoFrameSamplingPlanTest {

    @Test
    fun samplesFromZeroAtConfiguredInterval() {
        assertEquals(
            listOf(0L, 500L, 1_000L, 1_500L),
            VideoFrameSamplingPlan.timestamps(durationMs = 1_900L, intervalMs = 500L)
        )
    }

    @Test
    fun excludesDurationEndpoint() {
        assertEquals(
            listOf(0L, 500L),
            VideoFrameSamplingPlan.timestamps(durationMs = 1_000L, intervalMs = 500L)
        )
    }

    @Test
    fun enforcesMaximumFrameCount() {
        assertEquals(
            listOf(0L, 100L, 200L),
            VideoFrameSamplingPlan.timestamps(
                durationMs = 10_000L,
                intervalMs = 100L,
                maxFrames = 3
            )
        )
    }

    @Test
    fun widensSamplingIntervalToCoverLongVideo() {
        assertEquals(
            1_500L,
            VideoFrameSamplingPlan.intervalForDuration(durationMs = 180_000L, maxFrames = 120)
        )
        assertEquals(
            240_000L,
            VideoFrameSamplingPlan.intervalForDuration(durationMs = 8L * 60L * 60L * 1_000L)
        )
        assertEquals(
            VideoFrameSamplingPlan.MAX_INTERVAL_MS,
            VideoFrameSamplingPlan.intervalForDuration(durationMs = 120L * 60L * 60L * 1_000L)
        )
    }

    @Test
    fun honorsFasterRequestedIntervalForShortCineClips() {
        assertEquals(
            100L,
            VideoFrameSamplingPlan.intervalForDuration(
                durationMs = 2_000L,
                maxFrames = 24,
                minimumIntervalMs = 100L
            )
        )
    }

    @Test
    fun stillWidensFasterRequestedIntervalWhenClipExceedsFrameBudget() {
        assertEquals(
            500L,
            VideoFrameSamplingPlan.intervalForDuration(
                durationMs = 12_000L,
                maxFrames = 24,
                minimumIntervalMs = 100L
            )
        )
    }

    @Test
    fun rejectsInvalidDurationIntervalAndFrameLimit() {
        assertThrows(IllegalArgumentException::class.java) {
            VideoFrameSamplingPlan.timestamps(durationMs = 0L)
        }
        assertThrows(IllegalArgumentException::class.java) {
            VideoFrameSamplingPlan.timestamps(durationMs = 1_000L, intervalMs = 50L)
        }
        assertThrows(IllegalArgumentException::class.java) {
            VideoFrameSamplingPlan.timestamps(durationMs = 1_000L, maxFrames = 501)
        }
    }
}
