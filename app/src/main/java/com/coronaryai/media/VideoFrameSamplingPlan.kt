package com.coronaryai.media

/**
 * Builds bounded timestamps for sampling a video.
 *
 * The first frame is sampled at 0 ms. The duration endpoint is excluded because
 * seeking exactly to duration commonly returns no frame.
 */
object VideoFrameSamplingPlan {
    const val DEFAULT_INTERVAL_MS = 500L
    const val MIN_INTERVAL_MS = 100L
    const val MAX_INTERVAL_MS = 3_600_000L
    const val DEFAULT_MAX_FRAMES = 120
    const val MAX_ALLOWED_FRAMES = 500

    /**
     * Widens the sampling interval for long videos so the bounded frame budget
     * covers the clip instead of stopping near its beginning.
     */
    fun intervalForDuration(
        durationMs: Long,
        maxFrames: Int = DEFAULT_MAX_FRAMES,
        minimumIntervalMs: Long = DEFAULT_INTERVAL_MS
    ): Long {
        require(durationMs > 0L) { "Video duration must be positive." }
        require(maxFrames in 1..MAX_ALLOWED_FRAMES) {
            "Maximum frame count must be between 1 and $MAX_ALLOWED_FRAMES."
        }
        require(minimumIntervalMs in MIN_INTERVAL_MS..MAX_INTERVAL_MS) {
            "Minimum frame interval must be between $MIN_INTERVAL_MS and $MAX_INTERVAL_MS ms."
        }
        val coverageInterval = kotlin.math.ceil(durationMs.toDouble() / maxFrames).toLong()
        return maxOf(minimumIntervalMs, coverageInterval).coerceAtMost(MAX_INTERVAL_MS)
    }

    fun timestamps(
        durationMs: Long,
        intervalMs: Long = DEFAULT_INTERVAL_MS,
        maxFrames: Int = DEFAULT_MAX_FRAMES
    ): List<Long> {
        require(durationMs > 0L) { "Video duration must be positive." }
        require(intervalMs in MIN_INTERVAL_MS..MAX_INTERVAL_MS) {
            "Frame interval must be between $MIN_INTERVAL_MS and $MAX_INTERVAL_MS ms."
        }
        require(maxFrames in 1..MAX_ALLOWED_FRAMES) {
            "Maximum frame count must be between 1 and $MAX_ALLOWED_FRAMES."
        }

        val result = ArrayList<Long>(minOf(maxFrames, ((durationMs - 1L) / intervalMs + 1L).coerceAtMost(maxFrames.toLong()).toInt()))
        var timestampMs = 0L
        while (timestampMs < durationMs && result.size < maxFrames) {
            result += timestampMs
            if (Long.MAX_VALUE - timestampMs < intervalMs) break
            timestampMs += intervalMs
        }
        return result
    }
}
