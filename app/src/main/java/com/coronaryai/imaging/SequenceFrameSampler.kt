package com.coronaryai.imaging

/**
 * Selects a temporally distributed subset of quality-screened frames.
 * It preserves source provenance and never averages image pixels or clinical scores.
 */
object SequenceFrameSampler {
    fun select(
        assessments: List<FrameQualityResult>,
        maxFrames: Int
    ): List<FrameQualityResult> {
        require(maxFrames > 0) { "maxFrames must be positive" }
        val eligible = assessments
            .filter { it.usableForReview }
            .distinctBy { Triple(it.provenance.sourceId, it.provenance.frameIndex, it.provenance.timestampMillis) }
            .sortedWith(compareBy<FrameQualityResult> { timelinePosition(it) }
                .thenBy { it.provenance.frameIndex })

        if (eligible.size <= maxFrames) return eligible
        if (maxFrames == 1) return listOf(eligible.maxWith(
            compareBy<FrameQualityResult> { it.qualityScore }
                .thenBy { -timelinePosition(it) }
        ))

        val first = timelinePosition(eligible.first())
        val last = timelinePosition(eligible.last())
        val span = (last - first).coerceAtLeast(1L)
        val buckets = Array(maxFrames) { mutableListOf<FrameQualityResult>() }

        eligible.forEach { frame ->
            val normalized = (timelinePosition(frame) - first).toDouble() / span
            val bucket = (normalized * maxFrames).toInt().coerceIn(0, maxFrames - 1)
            buckets[bucket] += frame
        }

        val selected = buckets.mapNotNull { bucket ->
            bucket.maxWithOrNull(compareBy<FrameQualityResult> { it.qualityScore }
                .thenBy { -timelinePosition(it) })
        }.toMutableList()

        if (selected.size < maxFrames) {
            val selectedKeys = selected.map { identity(it) }.toSet()
            val remaining = eligible.filter { identity(it) !in selectedKeys }
                .sortedWith(compareByDescending<FrameQualityResult> { it.qualityScore }
                    .thenBy { timelinePosition(it) })
            selected += remaining.take(maxFrames - selected.size)
        }

        return selected.distinctBy { identity(it) }
            .sortedWith(compareBy<FrameQualityResult> { timelinePosition(it) }
                .thenBy { it.provenance.frameIndex })
            .take(maxFrames)
    }

    private fun timelinePosition(frame: FrameQualityResult): Long =
        frame.provenance.timestampMillis ?: frame.provenance.frameIndex

    private fun identity(frame: FrameQualityResult) =
        Triple(frame.provenance.sourceId, frame.provenance.frameIndex, frame.provenance.timestampMillis)
}
