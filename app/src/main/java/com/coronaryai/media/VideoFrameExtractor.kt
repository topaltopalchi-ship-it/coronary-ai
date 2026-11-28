package com.coronaryai.media

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri

data class VideoFrameExtractionResult(
    val durationMs: Long,
    val effectiveIntervalMs: Long,
    val framesDelivered: Int,
    val stoppedByConsumer: Boolean
)

/**
 * Samples one frame at a time from a local video URI.
 *
 * Call from a worker thread. The bitmap is valid only during [onFrame]; it is
 * recycled immediately after the callback returns. Consumers must not retain it.
 * The source video is opened read-only and is never modified.
 */
class VideoFrameExtractor {

    /**
     * Decodes one full-resolution frame for a user-selected timestamp.
     * The caller owns the returned bitmap and must recycle it when finished.
     */
    fun extractAt(context: Context, uri: Uri, timestampMs: Long): Bitmap? {
        require(timestampMs >= 0L) { "Timestamp cannot be negative." }
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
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
    ): VideoFrameExtractionResult {
        val retriever = MediaMetadataRetriever()
        var delivered = 0
        var stoppedByConsumer = false

        try {
            retriever.setDataSource(context, uri)
            val durationMs = retriever.extractMetadata(
                MediaMetadataRetriever.METADATA_KEY_DURATION
            )?.toLongOrNull() ?: throw IllegalArgumentException("Video duration is unavailable.")

            val effectiveIntervalMs = maxOf(
                intervalMs,
                VideoFrameSamplingPlan.intervalForDuration(durationMs, maxFrames)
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
