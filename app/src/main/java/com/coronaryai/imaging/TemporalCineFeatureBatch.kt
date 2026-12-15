package com.coronaryai.imaging

/**
 * One frame embedding produced by a shared frame encoder.
 *
 * The embedding is model input data, not a clinical measurement. Metadata must refer
 * to the same single-source, single-view Cine sequence.
 */
data class TemporalFrameFeature(
    val sourceId: String,
    val viewIdentifier: String,
    val frameIndex: Long,
    val timestampMillis: Long,
    val features: FloatArray
)

enum class TemporalFeatureBatchStatus {
    READY,
    INVALID_INPUT
}

data class TemporalCineFeatureBatch(
    /** Flattened time-major feature tensor with logical shape [1, maxFrames, featureSize]. */
    val features: FloatArray,
    /** 1.0 for real frames, 0.0 for padding; logical shape [1, maxFrames]. */
    val frameMask: FloatArray,
    /** Elapsed time from first frame, normalized to [0, 1]; padding values are zero. */
    val normalizedElapsedTime: FloatArray,
    val maxFrames: Int,
    val featureSize: Int,
    val validFrameCount: Int,
    val sourceId: String,
    val viewIdentifier: String,
    val researchOnly: Boolean = true
)

data class TemporalCineFeatureBatchResult(
    val status: TemporalFeatureBatchStatus,
    val batch: TemporalCineFeatureBatch? = null,
    val issues: List<String> = emptyList()
)

/**
 * Converts a variable-length, timestamped feature sequence into deterministic,
 * padded tensors for a future temporal model. It does not run inference.
 */
object TemporalCineFeatureBatcher {
    const val DEFAULT_MAX_FRAMES = 32
    const val MAX_FRAMES_LIMIT = 256
    const val MAX_FEATURE_SIZE = 16_384

    fun create(
        frames: List<TemporalFrameFeature>,
        maxFrames: Int = DEFAULT_MAX_FRAMES
    ): TemporalCineFeatureBatchResult {
        val issues = mutableListOf<String>()
        if (maxFrames !in 2..MAX_FRAMES_LIMIT) {
            issues += "maxFrames must be between 2 and $MAX_FRAMES_LIMIT."
        }
        if (frames.size < 2) {
            issues += "At least two frame embeddings are required for temporal batching."
        }
        if (frames.size > maxFrames) {
            issues += "Frame count exceeds maxFrames; sample the sequence explicitly before batching."
        }
        if (frames.isEmpty()) return rejected(issues)

        val sourceIds = frames.map { it.sourceId }.distinct()
        val views = frames.map { it.viewIdentifier }.distinct()
        if (sourceIds.size != 1 || sourceIds.singleOrNull().isNullOrBlank()) {
            issues += "All embeddings must belong to one non-blank source."
        }
        if (views.size != 1 || views.singleOrNull().isNullOrBlank()) {
            issues += "All embeddings must belong to one non-blank view."
        }
        if (frames.any { it.frameIndex < 0L || it.timestampMillis < 0L }) {
            issues += "Frame indices and timestamps must be non-negative."
        }
        if (frames.map { it.frameIndex }.distinct().size != frames.size) {
            issues += "Frame indices must be unique."
        }
        if (frames.map { it.timestampMillis }.distinct().size != frames.size) {
            issues += "Timestamps must be unique."
        }
        if (frames.zipWithNext().any { (a, b) ->
                b.frameIndex <= a.frameIndex || b.timestampMillis <= a.timestampMillis
            }
        ) {
            issues += "Frames must be supplied in strictly increasing frame-index and timestamp order."
        }

        val featureSizes = frames.map { it.features.size }.distinct()
        if (featureSizes.size != 1 || featureSizes.singleOrNull()?.let { it in 1..MAX_FEATURE_SIZE } != true) {
            issues += "Every frame must have the same supported non-empty feature size."
        }
        if (frames.any { frame -> frame.features.any { !it.isFinite() } }) {
            issues += "Feature vectors must contain only finite values."
        }
        if (issues.isNotEmpty()) return rejected(issues)

        val featureSize = frames.first().features.size
        val paddedFeatures = FloatArray(maxFrames * featureSize)
        val frameMask = FloatArray(maxFrames)
        val elapsed = FloatArray(maxFrames)
        val firstTimestamp = frames.first().timestampMillis
        val durationMillis = (frames.last().timestampMillis - firstTimestamp).toDouble()
        val safeDuration = durationMillis.coerceAtLeast(1.0)

        frames.forEachIndexed { index, frame ->
            frame.features.copyInto(
                destination = paddedFeatures,
                destinationOffset = index * featureSize
            )
            frameMask[index] = 1.0f
            elapsed[index] = ((frame.timestampMillis - firstTimestamp).toDouble() / safeDuration)
                .toFloat()
        }

        return TemporalCineFeatureBatchResult(
            status = TemporalFeatureBatchStatus.READY,
            batch = TemporalCineFeatureBatch(
                features = paddedFeatures,
                frameMask = frameMask,
                normalizedElapsedTime = elapsed,
                maxFrames = maxFrames,
                featureSize = featureSize,
                validFrameCount = frames.size,
                sourceId = frames.first().sourceId,
                viewIdentifier = frames.first().viewIdentifier
            )
        )
    }

    private fun rejected(issues: List<String>) = TemporalCineFeatureBatchResult(
        status = TemporalFeatureBatchStatus.INVALID_INPUT,
        issues = issues
    )
}
