package com.coronaryai.imaging

import android.graphics.Bitmap

/**
 * Preliminary, non-clinical image quality metrics.
 *
 * Thresholds are engineering heuristics only and require validation on
 * representative angiography systems and specialist-labelled images.
 */
data class ImageQualityMetrics(
    val sampledPixels: Int,
    val meanLuminance: Double,
    val luminanceStandardDeviation: Double,
    val brightPixelFraction: Double,
    val laplacianVariance: Double,
    val possibleLowContrast: Boolean,
    val possibleGlare: Boolean,
    val possibleBlur: Boolean
)

object ImageQualityAnalyzer {
    private const val MAX_SIDE = 512
    private const val LOW_CONTRAST_STDDEV = 18.0
    private const val GLARE_LUMINANCE = 245.0
    private const val GLARE_FRACTION = 0.08
    private const val LOW_LAPLACIAN_VARIANCE = 35.0

    /**
     * @param argbPixels row-major ARGB pixels. The input array is never modified.
     */
    fun analyze(width: Int, height: Int, argbPixels: IntArray): ImageQualityMetrics {
        require(width.toLong() * height.toLong() == argbPixels.size.toLong()) {
            "Pixel array size does not match image dimensions."
        }
        return analyzePixels(width, height) { x, y -> argbPixels[y * width + x] }
    }

    /**
     * Samples directly from a bitmap without allocating a full-resolution pixel array.
     * The caller must keep the bitmap alive and avoid modifying it during analysis.
     */
    fun analyze(bitmap: Bitmap): ImageQualityMetrics {
        require(!bitmap.isRecycled) { "Bitmap has already been recycled." }
        return analyzePixels(bitmap.width, bitmap.height) { x, y -> bitmap.getPixel(x, y) }
    }

    private fun analyzePixels(
        width: Int,
        height: Int,
        pixelAt: (x: Int, y: Int) -> Int
    ): ImageQualityMetrics {
        require(width > 2 && height > 2) { "Image dimensions must be at least 3x3." }

        val step = maxOf(1, kotlin.math.ceil(maxOf(width, height).toDouble() / MAX_SIDE).toInt())
        val sampleWidth = (width + step - 1) / step
        val sampleHeight = (height + step - 1) / step
        val luminance = DoubleArray(sampleWidth * sampleHeight)

        var sum = 0.0
        var sumSquares = 0.0
        var brightCount = 0
        var count = 0
        var sampleIndex = 0

        var y = 0
        while (y < height) {
            var x = 0
            while (x < width) {
                val color = pixelAt(x, y)
                val red = (color ushr 16) and 0xFF
                val green = (color ushr 8) and 0xFF
                val blue = color and 0xFF
                val value = 0.2126 * red + 0.7152 * green + 0.0722 * blue
                luminance[sampleIndex++] = value
                sum += value
                sumSquares += value * value
                if (value >= GLARE_LUMINANCE) brightCount++
                count++
                x += step
            }
            y += step
        }

        val mean = sum / count
        val variance = (sumSquares / count - mean * mean).coerceAtLeast(0.0)
        val standardDeviation = kotlin.math.sqrt(variance)
        val brightFraction = brightCount.toDouble() / count

        var laplacianSum = 0.0
        var laplacianSquares = 0.0
        var laplacianCount = 0
        for (row in 1 until sampleHeight - 1) {
            for (column in 1 until sampleWidth - 1) {
                val center = luminance[row * sampleWidth + column]
                val laplacian =
                    luminance[(row - 1) * sampleWidth + column] +
                    luminance[(row + 1) * sampleWidth + column] +
                    luminance[row * sampleWidth + column - 1] +
                    luminance[row * sampleWidth + column + 1] - 4.0 * center
                laplacianSum += laplacian
                laplacianSquares += laplacian * laplacian
                laplacianCount++
            }
        }

        val laplacianMean = if (laplacianCount == 0) 0.0 else laplacianSum / laplacianCount
        val laplacianVariance = if (laplacianCount == 0) 0.0 else {
            (laplacianSquares / laplacianCount - laplacianMean * laplacianMean).coerceAtLeast(0.0)
        }

        return ImageQualityMetrics(
            sampledPixels = count,
            meanLuminance = mean,
            luminanceStandardDeviation = standardDeviation,
            brightPixelFraction = brightFraction,
            laplacianVariance = laplacianVariance,
            possibleLowContrast = standardDeviation < LOW_CONTRAST_STDDEV,
            possibleGlare = brightFraction > GLARE_FRACTION,
            possibleBlur = laplacianVariance < LOW_LAPLACIAN_VARIANCE
        )
    }
}
