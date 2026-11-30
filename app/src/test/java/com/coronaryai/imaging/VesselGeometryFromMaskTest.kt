package com.coronaryai.imaging

import org.junit.Assert.*
import org.junit.Test

class VesselGeometryFromMaskTest {
    private val calibration = MetricCalibration(
        calibrationId = "geometry-mask-cal",
        sourceFrameId = "geometry-mask-frame",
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

    private fun mask(): SpatialSegmentationMask {
        val classes = IntArray(40 * 32)
        for (y in 12..18) for (x in 4..35) classes[y * 40 + x] = 1
        return SpatialSegmentationMask(
            40, 32, 2, classes,
            FrameProvenance("geometry-mask-frame", 0, 0, "TEST", 40, 32, 0)
        )
    }

    @Test fun connectsSampledMaskBoundariesToMillimeterGeometry() {
        val mask = mask()
        val graph = BinaryMaskSkeletonizer.extract(mask, 1) as SkeletonizationResult.Extracted
        val path = graph.graph.orderedSimplePathOrNull()!!
        val result = VesselGeometryFromMask.calculate(
            mask = mask,
            skeleton = graph.graph,
            calibration = calibration,
            referenceCenterlineIndices = listOf(2, 3),
            lesionCenterlineIndices = listOf(path.size / 2, path.size / 2 + 1)
        )
        assertTrue(result is VesselGeometryFromMaskResult.Measured)
        val geometry = (result as VesselGeometryFromMaskResult.Measured).geometry
        assertEquals(0.65, geometry.referenceDiameterMillimeters, 0.11)
        assertEquals(0.65, geometry.minimumLumenDiameterMillimeters, 0.11)
        assertEquals(0.0, geometry.diameterStenosisPercent, 1e-6)
        assertEquals(0.1, geometry.lesionLengthMillimeters, 0.11)
        assertTrue(geometry.researchOnly)
    }

    @Test fun rejectsDuplicateReferenceAndLesionIndices() {
        val mask = mask()
        val graph = BinaryMaskSkeletonizer.extract(mask, 1) as SkeletonizationResult.Extracted
        val result = VesselGeometryFromMask.calculate(
            mask, graph.graph, calibration,
            referenceCenterlineIndices = listOf(2, 3),
            lesionCenterlineIndices = listOf(3, 4)
        )
        assertTrue(result is VesselGeometryFromMaskResult.Rejected)
    }

    @Test fun rejectsMissingReferenceIndices() {
        val mask = mask()
        val graph = BinaryMaskSkeletonizer.extract(mask, 1) as SkeletonizationResult.Extracted
        val result = VesselGeometryFromMask.calculate(
            mask, graph.graph, calibration,
            referenceCenterlineIndices = listOf(2),
            lesionCenterlineIndices = listOf(3, 4)
        )
        assertTrue(result is VesselGeometryFromMaskResult.Rejected)
    }
}
