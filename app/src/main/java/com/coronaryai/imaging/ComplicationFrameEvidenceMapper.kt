package com.coronaryai.imaging

/**
 * Converts provenance from frames that actually passed through sequence inference
 * into the evidence records required by the complication-review contract.
 *
 * This adapter does not detect findings, infer cardiac phase, or create a candidate.
 * In particular, cardiac phase remains null because FrameProvenance does not establish
 * systole/diastole. A model or reviewer must not treat frame order as phase evidence.
 */
object ComplicationFrameEvidenceMapper {

    fun fromSequence(
        result: SequenceAnalysisResult,
        sourceId: String,
        frameIndices: Set<Long>
    ): List<ComplicationFrameEvidence> = fromProvenance(
        provenance = result.analyzedFrames.map { it.quality.provenance },
        sourceId = sourceId,
        frameIndices = frameIndices
    )

    /**
     * Maps only explicitly requested frames from one source. Missing frames fail closed
     * rather than silently producing incomplete evidence for a complication candidate.
     */
    fun fromProvenance(
        provenance: Collection<FrameProvenance>,
        sourceId: String,
        frameIndices: Set<Long>
    ): List<ComplicationFrameEvidence> {
        require(sourceId.isNotBlank()) { "A source identifier is required." }
        require(frameIndices.isNotEmpty()) { "At least one evidence frame must be requested." }
        require(frameIndices.all { it >= 0L }) { "Frame indices must be non-negative." }

        val matching = provenance.filter {
            it.sourceId == sourceId && it.frameIndex in frameIndices
        }
        val mappedIndices = matching.map { it.frameIndex }.toSet()
        require(mappedIndices == frameIndices) {
            "One or more requested evidence frames were not analyzed for this source."
        }
        require(matching.size == frameIndices.size) {
            "Evidence provenance contains duplicate frame identities."
        }

        return matching.map { frame ->
            require(frame.frameIndex <= Int.MAX_VALUE.toLong()) {
                "Frame index exceeds the complication evidence contract range."
            }
            require(frame.viewIdentifier.isNotBlank()) {
                "Evidence frame is missing its view identifier."
            }
            ComplicationFrameEvidence(
                sourceId = frame.sourceId,
                frameIndex = frame.frameIndex.toInt(),
                timestampMillis = frame.timestampMillis,
                viewIdentifier = frame.viewIdentifier,
                // Deliberately unknown: phase cannot be inferred from frame order.
                cardiacPhase = null
            )
        }.sortedWith(
            compareBy<ComplicationFrameEvidence> { it.timestampMillis ?: it.frameIndex.toLong() }
                .thenBy { it.frameIndex }
        )
    }
}
