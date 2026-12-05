package com.coronaryai.imaging

import org.junit.Assert.*
import org.junit.Test

class MaskCrossSectionSamplerTest {
    private val calibration = MetricCalibration(
        calibrationId = "sampler-cal",
        sourceFrameId = "sampler-frame",
        imageWidth = 40,
        imageHeight = 32,
        millimetersPerPixelX = 0.1,
        millimetersPerPixelY = 0.1,
        method = MetricCalibrationMethod.SAME_PLANE_REFERENCE_OBJECT,
        review = MetricCalibrationReview.APPROVED,
        evidenceReference = "calibration-evidence",
        reviewerReference = "reviewer",
        vesselPlaneMatchConfirmed = true,
        localRegionDescription = "synthetic same-plane test region",
        uncertaintyPercent = 1.0
    )

    private fun horizontalMask(): SpatialSegmentationMask {
        val classes = IntArray(40 * 32)
        for (y in 12..18) for (x in 4..35) classes[y * 40 + x] = 1
        return SpatialSegmentationMask(
            width = 40,
            height = 32,
            classCount = 2,
            classIndexByPixel = classes,
            provenance = FrameProvenance(
                sourceId = "sampler-frame",
                frameIndex = 0,
                timestampMillis = 0,
                sourceKind = "TEST",
                originalWidth = 40,
                originalHeight = 32,
                rotationDegrees = 0
            )
        )
    }

    @Test fun samplesBothMaskBoundariesAlongPerpendicularCrossSections() {
        val mask = horizontalMask()
        val skeleton = BinaryMaskSkeletonizer.extract(mask, 1)
        assertTrue(skeleton is SkeletonizationResult.Extracted)
        val graph = (skeleton as SkeletonizationResult.Extracted).graph
        val result = MaskCrossSectionSampler.sample(mask, graph, calibration)
        assertTrue(result is MaskCrossSectionSamplingResult.Sampled)
        val samples = (result as MaskCrossSectionSamplingResult.Sampled).samples
        assertEquals(graph.skeletonPixels.size, samples.size)
        assertTrue(samples.all { it.edgePair.centerlineIndex == it.centerlineIndex })
        val widths = samples.map {
            calibration.measureDistance(
                it.edgePair.firstXPixel, it.edgePair.firstYPixel,
                it.edgePair.secondXPixel, it.edgePair.secondYPixel
            )!!.valueMillimeters
        }
        assertTrue(widths.all { it in 0.60..0.80 })
    }

    @Test fun rejectsCalibrationWithDifferentImageDimensions() {
        val mask = horizontalMask()
        val graph = (BinaryMaskSkeletonizer.extract(mask, 1) as SkeletonizationResult.Extracted).graph
        val mismatched = calibration.copy(imageWidth = 80)
        val result = MaskCrossSectionSampler.sample(mask, graph, mismatched)
        assertTrue(result is MaskCrossSectionSamplingResult.Rejected)
    }

    @Test fun rejectsUnapprovedCalibration() {
        val mask = horizontalMask()
        val graph = (BinaryMaskSkeletonizer.extract(mask, 1) as SkeletonizationResult.Extracted).graph
        val result = MaskCrossSectionSampler.sample(
            mask, graph, calibration.copy(review = MetricCalibrationReview.PENDING)
        )
        assertTrue(result is MaskCrossSectionSamplingResult.Rejected)
    }

    @Test fun rejectsBranchedSkeleton() {
        val mask = horizontalMask()
        val branchPixels = buildSet {
            for (y in 3..17) for (x in 13..17) add(x to y)
            for (step in 0..10) for (offset in -2..2) {
                add((15 - step + offset) to (7 + step))
                add((15 + step + offset) to (7 + step))
            }
        }.filter { it.first in 0..39 && it.second in 0..31 }.toSet()
        val classes = IntArray(40 * 32)
        branchPixels.forEach { (x, y) -> classes[y * 40 + x] = 1 }
        val branchMask = mask.copy(classIndexByPixel = classes)
        val graph = BinaryMaskSkeletonizer.extract(branchMask, 1) as SkeletonizationResult.Extracted
        val result = MaskCrossSectionSampler.sample(branchMask, graph.graph, calibration)
        assertTrue(result is MaskCrossSectionSamplingResult.Rejected)
    }
}
