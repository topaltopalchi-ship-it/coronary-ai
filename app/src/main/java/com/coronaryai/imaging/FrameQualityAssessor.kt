package com.coronaryai.imaging

import android.graphics.Bitmap
import kotlin.math.sqrt

enum class FrameQualityIssue {
    INVALID_FRAME,
    TOO_DARK,
    TOO_BRIGHT,
    LOW_CONTRAST,
    POSSIBLE_BLUR,
    HIGH_INTERFRAME_MOTION
}

data class FrameQualityThresholds(
    val minMeanLuminance: Double = 0.045,
    val maxMeanLuminance: Double = 0.955,
    val minLuminanceStdDev: Double = 0.035,
    val minLaplacianVariance: Double = 0.0005,
    val maxClippedPixelFraction: Double = 0.35,
    val highMotionMeanDifference: Double = 0.22
) {
    init {
        require(minMeanLuminance in 0.0..1.0)
        require(maxMeanLuminance in 0.0..1.0)
        require(minMeanLuminance < maxMeanLuminance)
        require(minLuminanceStdDev in 0.0..1.0)
        require(minLaplacianVariance >= 0.0)
        require(maxClippedPixelFraction in 0.0..1.0)
        require(highMotionMeanDifference in 0.0..1.0)
    }
}

data class FrameQualityResult(
    val provenance: FrameProvenance,
    val meanLuminance: Double,
    val luminanceStdDev: Double,
    val laplacianVariance: Double,
    val clippedPixelFraction: Double,
    val interframeMeanDifference: Double?,
    val qualityScore: Int,
    val issues: Set<FrameQualityIssue>,
    val researchOnly: Boolean = true
) {
    val usableForReview: Boolean
        get() = issues.none {
            it == FrameQualityIssue.INVALID_FRAME ||
                it == FrameQualityIssue.TOO_DARK ||
                it == FrameQualityIssue.TOO_BRIGHT ||
                it == FrameQualityIssue.LOW_CONTRAST ||
                it == FrameQualityIssue.POSSIBLE_BLUR
        }
}

/**
 * Lightweight image-screening heuristics only. Thresholds must be calibrated against
 * representative Philips AlluraClarity recordings before operational use.
 * This is not a diagnostic image-quality metric and cannot validate vessel visibility.
 */
class FrameQualityAssessor(
    private val thresholds: FrameQualityThresholds = FrameQualityThresholds(),
    private val maxSampleSide: Int = 96
) {
    init {
        require(maxSampleSide in 16..512)
    }

    fun assess(
        bitmap: Bitmap,
        provenance: FrameProvenance,
        previousFrame: Bitmap? = null
    ): FrameQualityResult {
        if (bitmap.isRecycled || bitmap.width < 3 || bitmap.height < 3) {
            return invalid(provenance)
        }

        val current = sampleLuminance(bitmap)
        if (current.isEmpty()) return invalid(provenance)

        val mean = current.average()
        val variance = current.sumOf { (it - mean) * (it - mean) } / current.size
        val stdDev = sqrt(variance)
        val laplacianVariance = calculateLaplacianVariance(current, sampleWidth(bitmap), sampleHeight(bitmap))
        val clipped = current.count { it <= 0.02 || it >= 0.98 }.toDouble() / current.size
        val motion = previousFrame?.takeIf {
            !it.isRecycled && it.width == bitmap.width && it.height == bitmap.height &&
                it.width >= 3 && it.height >= 3
        }?.let { previous ->
            val prior = sampleLuminance(previous)
            if (prior.size == current.size) {
                current.indices.sumOf { kotlin.math.abs(current[it] - prior[it]) } / current.size
            } else null
        }

        val issues = linkedSetOf<FrameQualityIssue>()
        if (mean < thresholds.minMeanLuminance || clipped > thresholds.maxClippedPixelFraction && mean < 0.5) {
            issues += FrameQualityIssue.TOO_DARK
        }
        if (mean > thresholds.maxMeanLuminance || clipped > thresholds.maxClippedPixelFraction && mean >= 0.5) {
            issues += FrameQualityIssue.TOO_BRIGHT
        }
        if (stdDev < thresholds.minLuminanceStdDev) issues += FrameQualityIssue.LOW_CONTRAST
        if (laplacianVariance < thresholds.minLaplacianVariance) issues += FrameQualityIssue.POSSIBLE_BLUR
        if (motion != null && motion > thresholds.highMotionMeanDifference) {
            issues += FrameQualityIssue.HIGH_INTERFRAME_MOTION
        }

        val exposureScore = (1.0 - kotlin.math.abs(mean - 0.5) / 0.5).coerceIn(0.0, 1.0)
        val contrastScore = (stdDev / 0.20).coerceIn(0.0, 1.0)
        val sharpnessScore = (laplacianVariance / 0.02).coerceIn(0.0, 1.0)
        val clippingScore = (1.0 - clipped).coerceIn(0.0, 1.0)
        val score = ((exposureScore * 0.20 + contrastScore * 0.30 +
            sharpnessScore * 0.35 + clippingScore * 0.15) * 100.0).toInt().coerceIn(0, 100)

        return FrameQualityResult(
            provenance = provenance,
            meanLuminance = mean,
            luminanceStdDev = stdDev,
            laplacianVariance = laplacianVariance,
            clippedPixelFraction = clipped,
            interframeMeanDifference = motion,
            qualityScore = score,
            issues = issues
        )
    }

    private fun invalid(provenance: FrameProvenance) = FrameQualityResult(
        provenance, 0.0, 0.0, 0.0, 1.0, null, 0,
        setOf(FrameQualityIssue.INVALID_FRAME)
    )

    private fun sampleWidth(bitmap: Bitmap): Int =
        ((bitmap.width + samplingStep(bitmap) - 1) / samplingStep(bitmap)).coerceAtLeast(1)

    private fun sampleHeight(bitmap: Bitmap): Int =
        ((bitmap.height + samplingStep(bitmap) - 1) / samplingStep(bitmap)).coerceAtLeast(1)

    private fun samplingStep(bitmap: Bitmap): Int {
        val maxDimension = maxOf(bitmap.width, bitmap.height)
        return maxOf(1, (maxDimension + maxSampleSide - 1) / maxSampleSide)
    }

    private fun sampleLuminance(bitmap: Bitmap): DoubleArray {
        val step = samplingStep(bitmap)
        val width = sampleWidth(bitmap)
        val height = sampleHeight(bitmap)
        val values = DoubleArray(width * height)
        var index = 0
        var y = 0
        while (y < bitmap.height && index < values.size) {
            var x = 0
            while (x < bitmap.width && index < values.size) {
                val color = bitmap.getPixel(x, y)
                val red = (color shr 16 and 0xff) / 255.0
                val green = (color shr 8 and 0xff) / 255.0
                val blue = (color and 0xff) / 255.0
                values[index++] = 0.2126 * red + 0.7152 * green + 0.0722 * blue
                x += step
            }
            y += step
        }
        return if (index == values.size) values else values.copyOf(index)
    }

    private fun calculateLaplacianVariance(values: DoubleArray, width: Int, height: Int): Double {
        if (width < 3 || height < 3 || values.size != width * height) return 0.0
        val laplacians = ArrayList<Double>((width - 2) * (height - 2))
        for (y in 1 until height - 1) {
            for (x in 1 until width - 1) {
                val center = values[y * width + x]
                val laplacian = values[(y - 1) * width + x] +
                    values[(y + 1) * width + x] +
                    values[y * width + x - 1] +
                    values[y * width + x + 1] - 4.0 * center
                laplacians += laplacian
            }
        }
        val mean = laplacians.average()
        return laplacians.sumOf { (it - mean) * (it - mean) } / laplacians.size
    }
}
