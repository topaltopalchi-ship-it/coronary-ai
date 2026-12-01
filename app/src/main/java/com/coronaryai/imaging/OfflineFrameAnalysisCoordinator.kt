package com.coronaryai.imaging

import android.graphics.Bitmap

/**
 * Shared bitmap-to-model entry point for camera frames, extracted video frames,
 * decoded DICOM frames and still images.
 *
 * This class performs only the declared tensor preprocessing and generic research
 * inference. It does not assign coronary anatomy labels or produce clinical output.
 */
class OfflineFrameAnalysisCoordinator(
    private val pipeline: OfflineSegmentationPipeline,
    private val inputWidth: Int,
    private val inputHeight: Int,
    private val segmentationSpec: CoronarySegmentationSpec? = null
) : AutoCloseable {
    init {
        require(inputWidth in 16..CoronaryFramePreprocessor.MAX_SIDE)
        require(inputHeight in 16..CoronaryFramePreprocessor.MAX_SIDE)
        require(inputWidth.toLong() * inputHeight <= CoronaryFramePreprocessor.MAX_PIXELS)
    }

    fun analyze(
        bitmap: Bitmap,
        provenance: FrameProvenance
    ): OfflineSegmentationAnalysis {
        require(provenance.originalWidth > 0 && provenance.originalHeight > 0)
        val tensor = CoronaryFramePreprocessor.prepare(
            source = bitmap,
            targetWidth = inputWidth,
            targetHeight = inputHeight,
            provenance = provenance
        )
        return if (segmentationSpec != null) {
            pipeline.analyze(tensor, segmentationSpec)
        } else {
            pipeline.analyze(tensor)
        }
    }

    override fun close() = pipeline.close()
}
