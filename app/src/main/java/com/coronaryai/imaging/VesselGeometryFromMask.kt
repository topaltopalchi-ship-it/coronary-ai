package com.coronaryai.imaging

/**
 * Connects automatic mask boundary sampling to the existing metric geometry primitive.
 *
 * Reference/lesion index groups are supplied by an upstream research lesion-localization
 * stage. This class does not invent lesion location or reference segments.
 */
sealed class VesselGeometryFromMaskResult {
    data class Measured(val geometry: VesselGeometryResult) : VesselGeometryFromMaskResult()
    data class Rejected(val reason: String) : VesselGeometryFromMaskResult()
}

object VesselGeometryFromMask {
    fun calculate(
        mask: SpatialSegmentationMask,
        skeleton: BinarySkeletonGraph,
        calibration: MetricCalibration,
        referenceCenterlineIndices: List<Int>,
        lesionCenterlineIndices: List<Int>
    ): VesselGeometryFromMaskResult {
        if (referenceCenterlineIndices.size < 2) {
            return VesselGeometryFromMaskResult.Rejected("At least two reference indices are required")
        }
        if (lesionCenterlineIndices.size < 2) {
            return VesselGeometryFromMaskResult.Rejected("At least two lesion boundary indices are required to calculate lesion length")
        }
        val allIndices = referenceCenterlineIndices + lesionCenterlineIndices
        if (allIndices.any { it < 0 } || allIndices.distinct().size != allIndices.size) {
            return VesselGeometryFromMaskResult.Rejected("Cross-section indices must be unique and non-negative")
        }

        val sampling = MaskCrossSectionSampler.sample(mask, skeleton, calibration)
        if (sampling !is MaskCrossSectionSamplingResult.Sampled) {
            val reason = (sampling as MaskCrossSectionSamplingResult.Rejected).reason
            return VesselGeometryFromMaskResult.Rejected(reason)
        }
        val samplesByIndex = sampling.samples.associateBy { it.centerlineIndex }
        if (allIndices.any { it !in samplesByIndex }) {
            return VesselGeometryFromMaskResult.Rejected("A requested cross-section index is outside the sampled centerline")
        }

        val orderedPath = skeleton.orderedSimplePathOrNull()
            ?: return VesselGeometryFromMaskResult.Rejected("Skeleton has no unique ordered centerline")
        val sortedLesionIndices = lesionCenterlineIndices.sorted()
        if (sortedLesionIndices.last() >= orderedPath.size ||
            sortedLesionIndices.zipWithNext().any { (first, second) -> second != first + 1 }
        ) {
            return VesselGeometryFromMaskResult.Rejected("Lesion indices must form one contiguous centerline interval")
        }
        val centerline = orderedPath.map { VesselCenterlinePoint(it.x.toDouble(), it.y.toDouble()) }
        val lesionCenterline = centerline.subList(sortedLesionIndices.first(), sortedLesionIndices.last() + 1)
        val referencePairs = referenceCenterlineIndices.map { samplesByIndex.getValue(it).edgePair }
        val lesionPairs = sortedLesionIndices.map { samplesByIndex.getValue(it).edgePair }

        val geometry = VesselGeometryMeasurements.calculate(
            VesselGeometryInput(
                calibration = calibration,
                referenceDiameterPairs = referencePairs,
                lesionLumenDiameterPairs = lesionPairs,
                lesionCenterline = lesionCenterline,
                vesselCenterline = centerline
            )
        ) ?: return VesselGeometryFromMaskResult.Rejected(
            "Metric geometry validation rejected the sampled measurements"
        )
        return VesselGeometryFromMaskResult.Measured(geometry)
    }
}
