package com.coronaryai

import android.graphics.Bitmap
import kotlin.math.roundToInt

/**
 * Matches the preprocessing used by uzbtrust/stenoz src/dlstenosis.py and src/dlseg.py:
 * uint8 grayscale -> float32 -> min/max normalization with 1e-6 epsilon ->
 * NumPy reflect padding on bottom/right to dimensions divisible by 16.
 *
 * Input pixels are grayscale intensities in the 0..255 range. Each angiography
 * frame is processed independently; no patient metadata is accepted.
 */
object StenozPreprocessor {
    data class PreparedImage(
        val values: FloatArray,
        val originalHeight: Int,
        val originalWidth: Int,
        val paddedHeight: Int,
        val paddedWidth: Int
    )

    fun prepare(bitmap: Bitmap): PreparedImage {
        val width = bitmap.width
        val height = bitmap.height
        val argb = IntArray(width * height)
        bitmap.getPixels(argb, 0, width, 0, 0, width, height)
        val gray = FloatArray(argb.size) { index ->
            val pixel = argb[index]
            val red = (pixel shr 16) and 0xff
            val green = (pixel shr 8) and 0xff
            val blue = pixel and 0xff
            (0.299f * red + 0.587f * green + 0.114f * blue).roundToInt().toFloat()
        }
        return prepare(gray, height, width)
    }

    fun cropToOriginal(probabilityMap: FloatArray, prepared: PreparedImage): FloatArray {
        require(probabilityMap.size == prepared.paddedHeight * prepared.paddedWidth) {
            "Probability map dimensions do not match the prepared image."
        }
        val cropped = FloatArray(prepared.originalHeight * prepared.originalWidth)
        for (y in 0 until prepared.originalHeight) {
            System.arraycopy(
                probabilityMap,
                y * prepared.paddedWidth,
                cropped,
                y * prepared.originalWidth,
                prepared.originalWidth
            )
        }
        return cropped
    }

    fun prepare(grayPixels: FloatArray, height: Int, width: Int): PreparedImage {
        require(height > 0 && width > 0) { "Image dimensions must be positive." }
        require(grayPixels.size == height * width) {
            "Pixel count does not match image dimensions."
        }

        var minValue = Float.POSITIVE_INFINITY
        var maxValue = Float.NEGATIVE_INFINITY
        for (value in grayPixels) {
            require(value.isFinite()) { "Image contains a non-finite pixel value." }
            if (value < minValue) minValue = value
            if (value > maxValue) maxValue = value
        }
        val range = maxValue - minValue
        val normalized = FloatArray(grayPixels.size) { index ->
            (grayPixels[index] - minValue) / (range + 1e-6f)
        }

        val paddedHeight = ((height + 15) / 16) * 16
        val paddedWidth = ((width + 15) / 16) * 16
        val padded = FloatArray(paddedHeight * paddedWidth)

        for (y in 0 until paddedHeight) {
            val sourceY = reflectIndex(y, height)
            for (x in 0 until paddedWidth) {
                val sourceX = reflectIndex(x, width)
                padded[y * paddedWidth + x] = normalized[sourceY * width + sourceX]
            }
        }

        return PreparedImage(
            values = padded,
            originalHeight = height,
            originalWidth = width,
            paddedHeight = paddedHeight,
            paddedWidth = paddedWidth
        )
    }

    /** NumPy pad(mode="reflect") mapping; edge pixels are not repeated. */
    private fun reflectIndex(index: Int, length: Int): Int {
        if (length <= 1) return 0
        val period = 2 * (length - 1)
        val folded = index % period
        return if (folded < length) folded else period - folded
    }
}
