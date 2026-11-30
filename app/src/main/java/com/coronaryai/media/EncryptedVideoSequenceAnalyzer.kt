package com.coronaryai.media

import android.graphics.Bitmap
import java.io.File
import com.coronaryai.imaging.FrameProvenance
import com.coronaryai.imaging.OfflineSequenceAnalysisCoordinator
import com.coronaryai.imaging.SequenceAnalysisResult
import com.coronaryai.imaging.SequenceFrameInput

data class EncryptedVideoSequenceResult(
    val extraction: VideoFrameExtractionResult,
    val analysis: SequenceAnalysisResult
)

/**
 * Bridges an authenticated, locally encrypted video into the shared offline sequence
 * coordinator. Extractor-owned bitmaps are copied before its callback returns because
 * VideoFrameExtractor recycles each callback bitmap immediately afterwards.
 *
 * The result remains research-only. It does not establish coronary anatomy, calibration,
 * stenosis, QCA, physiology, SYNTAX, or a treatment recommendation.
 */
class EncryptedVideoSequenceAnalyzer(
    private val extractor: VideoFrameExtractor = VideoFrameExtractor()
) {
    fun analyze(
        encryptedFile: File,
        sourceId: String,
        coordinator: OfflineSequenceAnalysisCoordinator,
        viewIdentifier: String = "unspecified",
        acquisitionAngleDegrees: Double? = null,
        intervalMs: Long = VideoFrameSamplingPlan.DEFAULT_INTERVAL_MS,
        maxFrames: Int = 12
    ): EncryptedVideoSequenceResult {
        require(encryptedFile.isFile && encryptedFile.length() > 0L) {
            "Encrypted video file is unavailable."
        }
        require(sourceId.isNotBlank()) { "A stable video source identifier is required." }
        require(maxFrames in 1..12) { "Sequence analysis accepts at most 12 sampled frames." }
        require(viewIdentifier.isNotBlank()) { "View identifier cannot be blank." }
        require(acquisitionAngleDegrees == null || acquisitionAngleDegrees.isFinite()) {
            "Acquisition angle must be finite."
        }

        val inputs = ArrayList<SequenceFrameInput>(maxFrames)
        try {
            val extraction = extractor.extract(
                dataSource = EncryptedMediaStore.openDataSource(encryptedFile),
                intervalMs = intervalMs,
                maxFrames = maxFrames
            ) { timestampMs, extractedBitmap ->
                val ownedCopy = extractedBitmap.copy(Bitmap.Config.ARGB_8888, false)
                    ?: throw IllegalStateException("Could not copy an extracted video frame.")
                val index = inputs.size.toLong()
                inputs += SequenceFrameInput(
                    bitmap = ownedCopy,
                    provenance = FrameProvenance(
                        sourceId = sourceId,
                        frameIndex = index,
                        timestampMillis = timestampMs,
                        sourceKind = "VIDEO_INPUT",
                        originalWidth = extractedBitmap.width,
                        originalHeight = extractedBitmap.height,
                        rotationDegrees = 0,
                        viewIdentifier = viewIdentifier,
                        acquisitionAngleDegrees = acquisitionAngleDegrees
                    )
                )
                true
            }

            require(inputs.isNotEmpty()) { "No decodable frames were extracted from the encrypted video." }
            return EncryptedVideoSequenceResult(
                extraction = extraction,
                analysis = coordinator.analyze(inputs)
            )
        } finally {
            inputs.forEach { frame ->
                if (!frame.bitmap.isRecycled) frame.bitmap.recycle()
            }
        }
    }
}
