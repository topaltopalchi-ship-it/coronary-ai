package com.coronaryai

import kotlin.math.hypot

/**
 * Geometry-only lesion profile analysis.
 *
 * The caller must supply an ordered vessel centerline and a radius (in pixels)
 * measured from a validated vessel mask at each centerline sample. This class
 * does not extract a centerline or infer radii from ONNX probabilities.
 *
 * A lesion is reported only where complete proximal and distal reference
 * shoulders are available. Pixel lengths are never presented as millimetres.
 */
object LesionProfileAnalyzer {
    data class PixelPoint(val x: Float, val y: Float)

    data class Lesion(
        val startIndex: Int,
        val endIndex: Int,
        val lengthPixels: Float,
        val maxStenosisPercent: Float,
        val referenceRadiusPixels: Float
    )

    enum class Status {
        VALID_PROFILE_NO_LESION,
        LESIONS_FOUND,
        INSUFFICIENT_REFERENCE
    }

    data class Result(
        val status: Status,
        val lesions: List<Lesion>
    )

    /**
     * @param centerline ordered centerline samples from proximal to distal
     * @param radiiPixels vessel radii measured at the matching samples
     * @param thresholdPercent narrowing threshold used to form lesion runs
     * @param window number of samples in each reference shoulder
     * @param gap number of samples excluded next to the candidate lesion
     * @param minimumReferenceRadiusPixels rejects tiny/invalid references
     */
    fun analyze(
        centerline: List<PixelPoint>,
        radiiPixels: FloatArray,
        thresholdPercent: Float = 50f,
        window: Int = 10,
        gap: Int = 3,
        minimumReferenceRadiusPixels: Float = 2f
    ): Result {
        require(centerline.size == radiiPixels.size) {
            "Centerline and radius profile must have the same number of samples."
        }
        require(thresholdPercent in 1f..99f) { "Threshold must be between 1 and 99 percent." }
        require(window >= 1 && gap >= 0) { "Window must be positive and gap cannot be negative." }
        require(minimumReferenceRadiusPixels > 0f && minimumReferenceRadiusPixels.isFinite()) {
            "Minimum reference radius must be finite and positive."
        }
        require(centerline.all { it.x.isFinite() && it.y.isFinite() }) {
            "Centerline contains non-finite coordinates."
        }
        require(radiiPixels.all { it.isFinite() && it >= 0f }) {
            "Radius profile contains invalid values."
        }

        val size = radiiPixels.size
        val firstEvaluable = window + gap
        val lastEvaluable = size - window - gap - 1
        if (size < 2 * (window + gap) + 1 || firstEvaluable > lastEvaluable) {
            return Result(Status.INSUFFICIENT_REFERENCE, emptyList())
        }

        val stenosis = FloatArray(size) { Float.NaN }
        val reference = FloatArray(size) { Float.NaN }
        for (i in firstEvaluable..lastEvaluable) {
            val leftStart = i - gap - window
            val leftEnd = i - gap - 1
            val rightStart = i + gap + 1
            val rightEnd = i + gap + window

            var leftMax = 0f
            for (j in leftStart..leftEnd) leftMax = maxOf(leftMax, radiiPixels[j])
            var rightMax = 0f
            for (j in rightStart..rightEnd) rightMax = maxOf(rightMax, radiiPixels[j])

            val ref = minOf(leftMax, rightMax)
            if (ref < minimumReferenceRadiusPixels) continue
            reference[i] = ref
            stenosis[i] = ((1f - radiiPixels[i] / ref) * 100f).coerceIn(0f, 100f)
        }

        val validCount = stenosis.count { it.isFinite() }
        if (validCount == 0) return Result(Status.INSUFFICIENT_REFERENCE, emptyList())

        val lesions = mutableListOf<Lesion>()
        var i = firstEvaluable
        while (i <= lastEvaluable) {
            if (!stenosis[i].isFinite() || stenosis[i] < thresholdPercent) {
                i++
                continue
            }

            val start = i
            var end = i
            var maxNarrowing = stenosis[i]
            var minReference = reference[i]
            while (end + 1 <= lastEvaluable &&
                stenosis[end + 1].isFinite() &&
                stenosis[end + 1] >= thresholdPercent
            ) {
                end++
                maxNarrowing = maxOf(maxNarrowing, stenosis[end])
                minReference = minOf(minReference, reference[end])
            }

            var length = 0f
            for (j in start until end) {
                val a = centerline[j]
                val b = centerline[j + 1]
                length += hypot(b.x - a.x, b.y - a.y)
            }
            lesions += Lesion(
                startIndex = start,
                endIndex = end,
                lengthPixels = length,
                maxStenosisPercent = maxNarrowing,
                referenceRadiusPixels = minReference
            )
            i = end + 1
        }

        return if (lesions.isEmpty()) {
            Result(Status.VALID_PROFILE_NO_LESION, emptyList())
        } else {
            Result(Status.LESIONS_FOUND, lesions)
        }
    }
}
