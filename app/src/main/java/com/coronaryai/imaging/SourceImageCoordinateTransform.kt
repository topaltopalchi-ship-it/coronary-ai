package com.coronaryai.imaging

import kotlin.math.floor
import kotlin.math.abs

/**
 * Maps the decoded/resized frame coordinate grid to the source image grid.
 * This is a pixel-coordinate transform only; it is not a physical calibration.
 *
 * The transform is accepted only for aspect-ratio-preserving resize. If orientation,
 * crop, or other geometry cannot be represented by this scale-only transform, callers
 * must leave it absent and original-image projection will fail closed.
 */
data class SourceImageCoordinateTransform(
    val sourceImageWidth: Int,
    val sourceImageHeight: Int,
    val decodedFrameWidth: Int,
    val decodedFrameHeight: Int
) {
    init {
        require(sourceImageWidth > 0 && sourceImageHeight > 0)
        require(decodedFrameWidth > 0 && decodedFrameHeight > 0)
    }

    val preservesAspectRatio: Boolean
        get() {
            val sourceRatio = sourceImageWidth.toDouble() / sourceImageHeight
            val frameRatio = decodedFrameWidth.toDouble() / decodedFrameHeight
            return abs(sourceRatio - frameRatio) <= 1e-6 * maxOf(1.0, sourceRatio, frameRatio)
        }

    fun sourceToFramePixel(sourceX: Int, sourceY: Int): Pair<Int, Int>? {
        if (!preservesAspectRatio ||
            sourceX !in 0 until sourceImageWidth ||
            sourceY !in 0 until sourceImageHeight
        ) return null
        val frameX = floor((sourceX + 0.5) * decodedFrameWidth / sourceImageWidth)
            .toInt().coerceIn(0, decodedFrameWidth - 1)
        val frameY = floor((sourceY + 0.5) * decodedFrameHeight / sourceImageHeight)
            .toInt().coerceIn(0, decodedFrameHeight - 1)
        return frameX to frameY
    }
}
