package com.coronaryai

import kotlin.math.sqrt
import kotlin.math.roundToInt

/**
 * Converts a vessel probability map into radii along a caller-supplied,
 * ordered centerline. Distances are in pixels.
 *
 * This deliberately does not invent a centerline: automatic path extraction
 * from a coronary tree must handle branches and crossings separately.
 */
object VesselRadiusSampler {
    data class SampledRadii(
        val radiiPixels: FloatArray,
        val threshold: Float
    )

    /**
     * Thresholds the vessel probability map and computes an exact Euclidean
     * distance transform to the nearest background pixel. A one-pixel
     * background frame ensures vessels touching the image edge still have
     * a finite distance to background.
     */
    fun sample(
        probabilities: FloatArray,
        height: Int,
        width: Int,
        centerline: List<LesionProfileAnalyzer.PixelPoint>,
        threshold: Float = 0.5f
    ): SampledRadii {
        require(height > 0 && width > 0) { "Image dimensions must be positive." }
        require(probabilities.size == height * width) {
            "Probability map size does not match its dimensions."
        }
        require(threshold in 0.01f..0.99f) { "Threshold must be between 0.01 and 0.99." }
        require(centerline.isNotEmpty()) { "Centerline cannot be empty." }
        require(probabilities.all { it.isFinite() && it in 0f..1f }) {
            "Probability map contains invalid values."
        }
        require(centerline.all { it.x.isFinite() && it.y.isFinite() }) {
            "Centerline contains non-finite coordinates."
        }

        val paddedWidth = width + 2
        val paddedHeight = height + 2
        val infinity = 1e20
        val initial = DoubleArray(paddedWidth * paddedHeight) { 0.0 }

        // Foreground pixels are initialized to infinity; the padded frame
        // and all pixels below threshold remain zero-distance background.
        for (y in 0 until height) {
            for (x in 0 until width) {
                if (probabilities[y * width + x] >= threshold) {
                    initial[(y + 1) * paddedWidth + x + 1] = infinity
                }
            }
        }

        val vertical = DoubleArray(initial.size)
        val column = DoubleArray(paddedHeight)
        for (x in 0 until paddedWidth) {
            for (y in 0 until paddedHeight) column[y] = initial[y * paddedWidth + x]
            val transformed = distanceTransform1d(column)
            for (y in 0 until paddedHeight) vertical[y * paddedWidth + x] = transformed[y]
        }

        val squared = DoubleArray(initial.size)
        val row = DoubleArray(paddedWidth)
        for (y in 0 until paddedHeight) {
            for (x in 0 until paddedWidth) row[x] = vertical[y * paddedWidth + x]
            val transformed = distanceTransform1d(row)
            for (x in 0 until paddedWidth) squared[y * paddedWidth + x] = transformed[x]
        }

        val radii = FloatArray(centerline.size)
        centerline.forEachIndexed { index, point ->
            val x = point.x.roundToInt()
            val y = point.y.roundToInt()
            require(x in 0 until width && y in 0 until height) {
                "Centerline point is outside the image."
            }
            require(probabilities[y * width + x] >= threshold) {
                "Centerline point $index is outside the thresholded vessel mask."
            }
            val distanceSquared = squared[(y + 1) * paddedWidth + x + 1]
            radii[index] = sqrt(distanceSquared).toFloat()
            require(radii[index].isFinite() && radii[index] > 0f) {
                "Could not calculate a valid vessel radius at centerline point $index."
            }
        }
        return SampledRadii(radii, threshold)
    }

    /** Felzenszwalb-Huttenlocher exact squared Euclidean 1-D transform. */
    private fun distanceTransform1d(input: DoubleArray): DoubleArray {
        val n = input.size
        val sites = IntArray(n)
        val boundaries = DoubleArray(n + 1)
        val output = DoubleArray(n)
        var k = 0
        sites[0] = 0
        boundaries[0] = Double.NEGATIVE_INFINITY
        boundaries[1] = Double.POSITIVE_INFINITY

        for (q in 1 until n) {
            var intersection: Double
            while (true) {
                val p = sites[k]
                intersection = ((input[q] + q.toDouble() * q) -
                    (input[p] + p.toDouble() * p)) / (2.0 * (q - p))
                if (intersection > boundaries[k] || k == 0) break
                k--
            }
            if (intersection <= boundaries[k] && k == 0) {
                // The new parabola dominates the first site.
                sites[0] = q
                boundaries[0] = Double.NEGATIVE_INFINITY
                boundaries[1] = Double.POSITIVE_INFINITY
            } else {
                k++
                sites[k] = q
                boundaries[k] = intersection
                boundaries[k + 1] = Double.POSITIVE_INFINITY
            }
        }

        k = 0
        for (q in 0 until n) {
            while (boundaries[k + 1] < q.toDouble()) k++
            val delta = q - sites[k]
            output[q] = delta.toDouble() * delta + input[sites[k]]
        }
        return output
    }
}
