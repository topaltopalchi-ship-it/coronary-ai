package com.coronaryai.imaging

import kotlin.math.floor

/**
 * Exact geometric letterbox transform used before model inference.
 *
 * Pixel coordinates refer to pixel centers. This object lets a lower-resolution model
 * output be projected back to the original source-frame grid without treating model
 * pixels as millimetres or silently stretching anatomy.
 */
data class FrameCoordinateTransform(
    val sourceWidth: Int,
    val sourceHeight: Int,
    val modelInputWidth: Int,
    val modelInputHeight: Int,
    val scaledContentWidth: Int,
    val scaledContentHeight: Int,
    val paddingLeft: Int,
    val paddingTop: Int
) {
    init {
        require(sourceWidth > 0 && sourceHeight > 0)
        require(modelInputWidth > 0 && modelInputHeight > 0)
        require(scaledContentWidth in 1..modelInputWidth)
        require(scaledContentHeight in 1..modelInputHeight)
        require(paddingLeft >= 0 && paddingTop >= 0)
        require(paddingLeft + scaledContentWidth <= modelInputWidth)
        require(paddingTop + scaledContentHeight <= modelInputHeight)
    }

    /**
     * Returns the nearest output-mask pixel corresponding to a source pixel center.
     * Null means invalid output dimensions or a coordinate outside the model content.
     */
    fun sourceToOutputPixel(
        sourceX: Int,
        sourceY: Int,
        outputWidth: Int,
        outputHeight: Int
    ): Pair<Int, Int>? {
        if (sourceX !in 0 until sourceWidth || sourceY !in 0 until sourceHeight ||
            outputWidth <= 0 || outputHeight <= 0
        ) return null

        val modelX = paddingLeft +
            (sourceX + 0.5) * scaledContentWidth / sourceWidth - 0.5
        val modelY = paddingTop +
            (sourceY + 0.5) * scaledContentHeight / sourceHeight - 0.5
        if (modelX < paddingLeft - 0.5 ||
            modelX > paddingLeft + scaledContentWidth - 0.5 ||
            modelY < paddingTop - 0.5 ||
            modelY > paddingTop + scaledContentHeight - 0.5
        ) return null

        // At exact half-pixel ties choose the lower index. This avoids selecting
        // an output sample whose center lies in the letterbox padding after downsampling.
        val outputXCoordinate = (modelX + 0.5) * outputWidth / modelInputWidth - 0.5
        val outputYCoordinate = (modelY + 0.5) * outputHeight / modelInputHeight - 0.5
        val outputX = floor(outputXCoordinate + 0.5 - 1e-9)
            .toInt().coerceIn(0, outputWidth - 1)
        val outputY = floor(outputYCoordinate + 0.5 - 1e-9)
            .toInt().coerceIn(0, outputHeight - 1)
        return outputX to outputY
    }
}
