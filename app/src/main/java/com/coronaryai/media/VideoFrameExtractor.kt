package com.coronaryai.media

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaDataSource
import android.media.MediaMetadataRetriever
import android.net.Uri

data class VideoFrameExtractionResult(
    val durationMs: Long,
    val effectiveIntervalMs: Long,
    val framesDelivered: Int,
    val stoppedByConsumer: Boolean
)

/**
 * Samples a local video or authenticated encrypted media source on a worker thread.
 * Callback bitmaps are recycled immediately after [onFrame] returns.
 */
class VideoFrameExtractor {

    fun extractAt(context: Context, uri: Uri, timestampMs: Long): Bitmap? =
        extractAtInternal(timestampMs) { it.setDataSource(context, uri) }

    fun extractAt(dataSource: MediaDataSource, timestampMs: Long): Bitmap? {
        return try {
            extractAtInternal(timestampMs) { it.setDataSource(dataSource) }
        } finally {
            dataSource.close()
        }
    }

    private fun extractAtInternal(
        timestampMs: Long,
        configure: (MediaMetadataRetriever) -> Unit
    ): Bitmap? {
        require(timestampMs >= 0L) { "Timestamp cannot be negative." }
        val retriever = MediaMetadataRetriever()
        return try {
            configure(retriever)
            retriever.getFrameAtTime(
                timestampMs * 1_000L,
                MediaMetadataRetriever.OPTION_CLOSEST
            )
        } finally {
            retriever.release()
        }
    }

    fun extract(
        context: Context,
        uri: Uri,
        intervalMs: Long = VideoFrameSamplingPlan.DEFAULT_INTERVAL_MS,
        maxFrames: Int = VideoFrameSamplingPlan.DEFAULT_MAX_FRAMES,
        onFrame: (timestampMs: Long, bitmap: Bitmap) -> Boolean
    ): VideoFrameExtractionResult = extractInternal(
        intervalMs, maxFrames, { it.setDataSource(context, uri) }, onFrame
    )

    fun extract(
        dataSource: MediaDataSource,
        intervalMs: Long = VideoFrameSamplingPlan.DEFAULT_INTERVAL_MS,
        maxFrames: Int = VideoFrameSamplingPlan.DEFAULT_MAX_FRAMES,
        onFrame: (timestampMs: Long, bitmap: Bitmap) -> Boolean
    ): VideoFrameExtractionResult {
        return try {
            extractInternal(intervalMs, maxFrames, { it.setDataSource(dataSource) }, onFrame)
        } finally {
            dataSource.close()
        }
    }

    private fun extractInternal(
        intervalMs: Long,
        maxFrames: Int,
        configure: (MediaMetadataRetriever) -> Unit,
        onFrame: (timestampMs: Long, bitmap: Bitmap) -> Boolean
    ): VideoFrameExtractionResult {
        val retriever = MediaMetadataRetriever()
        var delivered = 0
        var stoppedByConsumer = false
        try {
            configure(retriever)
            val durationMs = retriever.extractMetadata(
                MediaMetadataRetriever.METADATA_KEY_DURATION
            )?.toLongOrNull() ?: throw IllegalArgumentException("Video duration is unavailable.")

            val effectiveIntervalMs = VideoFrameSamplingPlan.intervalForDuration(
                durationMs = durationMs,
                maxFrames = maxFrames,
                minimumIntervalMs = intervalMs
            )
            val timestamps = VideoFrameSamplingPlan.timestamps(
                durationMs = durationMs,
                intervalMs = effectiveIntervalMs,
                maxFrames = maxFrames
            )

            for (timestampMs in timestamps) {
                val frame = retriever.getFrameAtTime(
                    timestampMs * 1_000L,
                    MediaMetadataRetriever.OPTION_CLOSEST
                ) ?: continue

                val shouldContinue = try {
                    onFrame(timestampMs, frame)
                } finally {
                    if (!frame.isRecycled) frame.recycle()
                }
                delivered += 1
                if (!shouldContinue) {
                    stoppedByConsumer = true
                    break
                }
            }
            return VideoFrameExtractionResult(
                durationMs = durationMs,
                effectiveIntervalMs = effectiveIntervalMs,
                framesDelivered = delivered,
                stoppedByConsumer = stoppedByConsumer
            )
        } finally {
            retriever.release()
        }
    }
}
