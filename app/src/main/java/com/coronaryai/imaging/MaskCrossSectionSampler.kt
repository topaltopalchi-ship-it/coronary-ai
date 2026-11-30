package com.coronaryai.imaging

import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Research-only boundary sampling from a class mask along an ordered, unbranched skeleton.
 *
 * The mask and calibration must use exactly the same image coordinate system. This
 * intentionally rejects resized model masks until an explicit, reviewed transform exists.
 */
data class MaskCrossSectionSample(
    val centerlineIndex: Int,
    val edgePair: VesselEdgePair
)

sealed class MaskCrossSectionSamplingResult {
    data class Sampled(val samples: List<MaskCrossSectionSample>) : MaskCrossSectionSamplingResult()
    data class Rejected(val reason: String) : MaskCrossSectionSamplingResult()
}

object MaskCrossSectionSampler {
    const val DEFAULT_MAXIMUM_HALF_WIDTH_MM = 10.0
    private const val STEP_IN_MIN_PIXEL_UNITS = 0.5
    private const val MAX_STEPS_PER_SIDE = 100_000

    fun sample(
        mask: SpatialSegmentationMask,
        graph: BinarySkeletonGraph,
        calibration: MetricCalibration,
        maximumHalfWidthMillimeters: Double = DEFAULT_MAXIMUM_HALF_WIDTH_MM
    ): MaskCrossSectionSamplingResult {
        if (!calibration.isUsableForResearchMeasurement) {
            return MaskCrossSectionSamplingResult.Rejected("Metric calibration is not approved")
        }
        if (mask.width != calibration.imageWidth || mask.height != calibration.imageHeight ||
            graph.width != mask.width || graph.height != mask.height
        ) {
            return MaskCrossSectionSamplingResult.Rejected(
                "Mask, skeleton and calibration must share identical image dimensions"
            )
        }
        if (graph.classIndex !in 0 until mask.classCount) {
            return MaskCrossSectionSamplingResult.Rejected("Skeleton class is outside mask class range")
        }
        if (!maximumHalfWidthMillimeters.isFinite() || maximumHalfWidthMillimeters <= 0.0) {
            return MaskCrossSectionSamplingResult.Rejected("Maximum half-width must be finite and positive")
        }
        val path = graph.orderedSimplePathOrNull()
            ?: return MaskCrossSectionSamplingResult.Rejected("Skeleton is branched or has no unique ordered path")
        if (path.size < 3) {
            return MaskCrossSectionSamplingResult.Rejected("At least three centerline points are required")
        }

        val stepMm = minOf(
            calibration.millimetersPerPixelX,
            calibration.millimetersPerPixelY
        ) * STEP_IN_MIN_PIXEL_UNITS
        if (!stepMm.isFinite() || stepMm <= 0.0) {
            return MaskCrossSectionSamplingResult.Rejected("Invalid metric sampling step")
        }
        val maxSteps = kotlin.math.ceil(maximumHalfWidthMillimeters / stepMm).toInt()
        if (maxSteps !in 1..MAX_STEPS_PER_SIDE) {
            return MaskCrossSectionSamplingResult.Rejected("Sampling radius exceeds safety limit")
        }

        val samples = ArrayList<MaskCrossSectionSample>(path.size)
        for (index in path.indices) {
            val center = path[index]
            val previous = path[if (index == 0) index else index - 1]
            val next = path[if (index == path.lastIndex) index else index + 1]
            val tangentXmm = (next.x - previous.x) * calibration.millimetersPerPixelX
            val tangentYmm = (next.y - previous.y) * calibration.millimetersPerPixelY
            val tangentLength = hypot(tangentXmm, tangentYmm)
            if (!tangentLength.isFinite() || tangentLength <= 0.0) {
                return MaskCrossSectionSamplingResult.Rejected("Centerline contains a zero-length tangent")
            }
            if (mask.classAt(center.x, center.y) != graph.classIndex) {
                return MaskCrossSectionSamplingResult.Rejected("Centerline leaves its target segmentation class")
            }

            // Unit normal in millimetre space; convert its movement back to pixel axes.
            val normalXmm = -tangentYmm / tangentLength
            val normalYmm = tangentXmm / tangentLength
            val negativeBoundary = findBoundary(
                mask, graph.classIndex, center.x.toDouble(), center.y.toDouble(),
                -normalXmm, -normalYmm, calibration, stepMm, maxSteps
            ) ?: return MaskCrossSectionSamplingResult.Rejected(
                "Could not safely locate one side of a vessel boundary"
            )
            val positiveBoundary = findBoundary(
                mask, graph.classIndex, center.x.toDouble(), center.y.toDouble(),
                normalXmm, normalYmm, calibration, stepMm, maxSteps
            ) ?: return MaskCrossSectionSamplingResult.Rejected(
                "Could not safely locate the opposite vessel boundary"
            )

            samples += MaskCrossSectionSample(
                centerlineIndex = index,
                edgePair = VesselEdgePair(
                    firstXPixel = negativeBoundary.first,
                    firstYPixel = negativeBoundary.second,
                    secondXPixel = positiveBoundary.first,
                    secondYPixel = positiveBoundary.second,
                    centerlineIndex = index
                )
            )
        }
        return MaskCrossSectionSamplingResult.Sampled(samples)
    }

    private fun findBoundary(
        mask: SpatialSegmentationMask,
        targetClassIndex: Int,
        centerX: Double,
        centerY: Double,
        directionXmm: Double,
        directionYmm: Double,
        calibration: MetricCalibration,
        stepMm: Double,
        maxSteps: Int
    ): Pair<Double, Double>? {
        var lastInsideOffset = 0.0
        for (step in 1..maxSteps) {
            val offsetMm = step * stepMm
            val x = centerX + directionXmm * offsetMm / calibration.millimetersPerPixelX
            val y = centerY + directionYmm * offsetMm / calibration.millimetersPerPixelY
            if (x !in 0.0..(mask.width - 1).toDouble() ||
                y !in 0.0..(mask.height - 1).toDouble()
            ) return null
            val pixelX = x.roundToInt()
            val pixelY = y.roundToInt()
            if (mask.classAt(pixelX, pixelY) != targetClassIndex) {
                // Midpoint between the last in-class and first out-of-class sample.
                val boundaryOffset = (lastInsideOffset + offsetMm) / 2.0
                return Pair(
                    centerX + directionXmm * boundaryOffset / calibration.millimetersPerPixelX,
                    centerY + directionYmm * boundaryOffset / calibration.millimetersPerPixelY
                )
            }
            lastInsideOffset = offsetMm
        }
        return null
    }
}
