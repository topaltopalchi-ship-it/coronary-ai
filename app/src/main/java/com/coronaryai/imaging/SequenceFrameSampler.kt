package com.coronaryai.imaging

/**
 * Selects a temporally distributed subset of quality-screened frames.
 * Sampling is stratified within each view so one long view cannot silently crowd out
 * every other acquisition view. Within each temporal bin, the highest-quality frame wins.
 * It preserves provenance and never averages image pixels or clinical scores.
 */
object SequenceFrameSampler {
    fun select(
        assessments: List<FrameQualityResult>,
        maxFrames: Int
    ): List<FrameQualityResult> {
        require(maxFrames > 0) { "maxFrames must be positive" }
        val eligible = assessments
            .filter { it.usableForReview }
            .distinctBy { identity(it) }
            .sortedWith(compareBy<FrameQualityResult> { timelinePosition(it) }
                .thenBy { it.provenance.frameIndex })

        if (eligible.size <= maxFrames) return eligible
        if (maxFrames == 1) {
            return listOf(eligible.maxWith(
                compareBy<FrameQualityResult> { it.qualityScore }
                    .thenBy { -timelinePosition(it) }
            ))
        }

        val groups = eligible.groupBy {
            it.provenance.viewIdentifier.ifBlank { "unspecified" }
        }.toSortedMap(compareBy<String> { view ->
            eligible.filter { (it.provenance.viewIdentifier.ifBlank { "unspecified" }) == view }
                .minOf { timelinePosition(it) }
        }.thenBy { it })

        val selectedGroups = if (groups.size <= maxFrames) {
            groups
        } else {
            groups.entries
                .sortedWith(compareByDescending<Map.Entry<String, List<FrameQualityResult>>> {
                    it.value.maxOf { frame -> frame.qualityScore }
                }.thenBy { entry -> entry.value.minOf { timelinePosition(it) } })
                .take(maxFrames)
                .associate { it.key to it.value }
        }

        val quotas = selectedGroups.keys.associateWith { 1 }.toMutableMap()
        var remaining = maxFrames - quotas.size
        while (remaining > 0) {
            val expandable = selectedGroups.entries
                .filter { (view, frames) -> (quotas[view] ?: 0) < frames.size }
                .sortedBy { (view, frames) ->
                    val selectedCount = quotas[view] ?: 0
                    frames.size.toDouble() / (selectedCount + 1)
                }
                .reversed()
            if (expandable.isEmpty()) break
            for ((view, frames) in expandable) {
                if (remaining == 0) break
                val current = quotas[view] ?: 0
                if (current < frames.size) {
                    quotas[view] = current + 1
                    remaining--
                }
            }
        }

        return selectedGroups.flatMap { (view, frames) ->
            selectWithinView(frames, quotas[view] ?: 0)
        }.distinctBy { identity(it) }
            .sortedWith(compareBy<FrameQualityResult> { timelinePosition(it) }
                .thenBy { it.provenance.frameIndex })
            .take(maxFrames)
    }

    private fun selectWithinView(
        frames: List<FrameQualityResult>,
        requestedCount: Int
    ): List<FrameQualityResult> {
        val ordered = frames.sortedWith(
            compareBy<FrameQualityResult> { timelinePosition(it) }
                .thenBy { it.provenance.frameIndex }
        )
        val count = requestedCount.coerceIn(0, ordered.size)
        if (count == 0) return emptyList()
        if (count == ordered.size) return ordered

        return (0 until count).mapNotNull { bucket ->
            val start = bucket * ordered.size / count
            val end = (bucket + 1) * ordered.size / count
            ordered.subList(start, end).maxWithOrNull(
                compareBy<FrameQualityResult> { it.qualityScore }
                    .thenBy { -timelinePosition(it) }
            )
        }
    }

    private fun timelinePosition(frame: FrameQualityResult): Long =
        frame.provenance.timestampMillis ?: frame.provenance.frameIndex

    private fun identity(frame: FrameQualityResult) =
        Triple(frame.provenance.sourceId, frame.provenance.frameIndex, frame.provenance.timestampMillis)
}
