package com.coronaryai

import kotlin.math.hypot
import kotlin.math.roundToInt

data class PixelRulerPoint(val x: Float, val y: Float) {
    fun distanceTo(other: PixelRulerPoint): Double =
        hypot((other.x - x).toDouble(), (other.y - y).toDouble())
}

/**
 * Shared fit-center mapping for the image drawn in the ruler and touch input.
 * All source coordinates are expressed in source-image pixel units.
 */
data class PixelRulerLayout(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
    val imageWidth: Int,
    val imageHeight: Int
) {
    init {
        require(left.isFinite() && top.isFinite())
        require(width.isFinite() && height.isFinite() && width > 0f && height > 0f)
        require(imageWidth > 0 && imageHeight > 0)
    }

    fun mapTouch(x: Float, y: Float): PixelRulerPoint? {
        if (!x.isFinite() || !y.isFinite()) return null
        if (x < left || y < top || x > left + width || y > top + height) return null
        return PixelRulerPoint(
            x = (((x - left) / width) * imageWidth).coerceIn(0f, imageWidth - 1f),
            y = (((y - top) / height) * imageHeight).coerceIn(0f, imageHeight - 1f)
        )
    }

    fun toCanvas(point: PixelRulerPoint): PixelRulerPoint = PixelRulerPoint(
        left + point.x * width / imageWidth,
        top + point.y * height / imageHeight
    )

    companion object {
        fun fitCenter(
            canvasWidth: Float,
            canvasHeight: Float,
            imageWidth: Int,
            imageHeight: Int
        ): PixelRulerLayout? {
            if (!canvasWidth.isFinite() || !canvasHeight.isFinite() ||
                canvasWidth <= 0f || canvasHeight <= 0f ||
                imageWidth <= 0 || imageHeight <= 0
            ) return null
            val scale = minOf(canvasWidth / imageWidth, canvasHeight / imageHeight)
            val drawnWidth = (imageWidth * scale).roundToInt().coerceAtLeast(1).toFloat()
            val drawnHeight = (imageHeight * scale).roundToInt().coerceAtLeast(1).toFloat()
            return PixelRulerLayout(
                left = ((canvasWidth - drawnWidth) / 2f).roundToInt().toFloat(),
                top = ((canvasHeight - drawnHeight) / 2f).roundToInt().toFloat(),
                width = drawnWidth,
                height = drawnHeight,
                imageWidth = imageWidth,
                imageHeight = imageHeight
            )
        }
    }
}
