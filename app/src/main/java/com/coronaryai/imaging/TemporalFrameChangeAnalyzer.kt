package com.coronaryai.imaging

import android.graphics.Bitmap

/**
 * Estimates temporal frame-to-frame image change.
 *
 * This is only a coarse scene-change/motion proxy. It does not distinguish
 * camera movement, vessel motion, contrast flow, heartbeat, or anatomy changes.
 */
object TemporalFrameChangeAnalyzer {
    const val DEFAULT_SAMPLE_SIDE = 64

    fun sampleLuminance(bitmap: Bitmap, sampleSide: Int = DEFAULT_SAMPLE_SIDE): IntArray {
        require(!bitmap.isRecycled) { "Bitmap has already been recycled." }
        require(sampleSide in 8..128) { "Sample side must be between 8 and 128." }
        val values = IntArray(sampleSide * sampleSide)
        for (row in 0 until sampleSide) {
            val y = ((row.toLong() * bitmap.height) / sampleSide).toInt().coerceAtMost(bitmap.height - 1)
            for (column in 0 until sampleSide) {
                val x = ((column.toLong() * bitmap.width) / sampleSide).toInt().coerceAtMost(bitmap.width - 1)
                val color = bitmap.getPixel(x, y)
                val red = (color ushr 16) and 0xFF
                val green = (color ushr 8) and 0xFF
                val blue = color and 0xFF
                values[row * sampleSide + column] =
                    (0.2126 * red + 0.7152 * green + 0.0722 * blue).toInt()
            }
        }
        return values
    }

    /** Returns normalized mean absolute luminance difference in the range 0..1. */
    fun meanAbsoluteDifference(previous: IntArray, current: IntArray): Double {
        require(previous.isNotEmpty() && previous.size == current.size) {
            "Frame samples must have the same non-zero size."
        }
        var total = 0L
        for (index in previous.indices) {
            require(previous[index] in 0..255 && current[index] in 0..255) {
                "Luminance samples must be in the range 0..255."
            }
            total += kotlin.math.abs(previous[index] - current[index])
        }
        return total.toDouble() / previous.size / 255.0
    }
}
