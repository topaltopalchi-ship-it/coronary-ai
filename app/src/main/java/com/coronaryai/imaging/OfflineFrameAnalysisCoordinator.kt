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
    inputWidth: Int,
    inputHeight: Int,
    segmentationSpec: CoronarySegmentationSpec? = null
) : AutoCloseable {
    @Volatile private var configuredInputWidth: Int = inputWidth
    @Volatile private var configuredInputHeight: Int = inputHeight
    @Volatile private var configuredSegmentationSpec: CoronarySegmentationSpec? = segmentationSpec

    init {
        validateInputSize(inputWidth, inputHeight)
    }

    @Synchronized
    fun updateModelContract(
        inputWidth: Int,
        inputHeight: Int,
        segmentationSpec: CoronarySegmentationSpec
    ) {
        validateInputSize(inputWidth, inputHeight)
        configuredInputWidth = inputWidth
        configuredInputHeight = inputHeight
        configuredSegmentationSpec = segmentationSpec
    }

    private fun validateInputSize(width: Int, height: Int) {
        require(width in 16..CoronaryFramePreprocessor.MAX_SIDE)
        require(height in 16..CoronaryFramePreprocessor.MAX_SIDE)
        require(width.toLong() * height <= CoronaryFramePreprocessor.MAX_PIXELS)
    }

    @Synchronized
    fun analyze(
        bitmap: Bitmap,
        provenance: FrameProvenance
    ): OfflineSegmentationAnalysis {
        require(provenance.originalWidth > 0 && provenance.originalHeight > 0)
        val tensor = CoronaryFramePreprocessor.prepare(
            source = bitmap,
            targetWidth = configuredInputWidth,
            targetHeight = configuredInputHeight,
            provenance = provenance
        )
        val activeSpec = configuredSegmentationSpec
        return if (activeSpec != null) {
            pipeline.analyze(tensor, activeSpec)
        } else {
            pipeline.analyze(tensor)
        }
    }

    override fun close() = pipeline.close()
}
