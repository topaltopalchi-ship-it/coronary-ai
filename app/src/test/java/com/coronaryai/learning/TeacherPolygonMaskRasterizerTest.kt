package com.coronaryai.learning

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TeacherPolygonMaskRasterizerTest {
    private fun rectangle(
        label: String,
        left: Double = 0.25,
        top: Double = 0.25,
        right: Double = 0.75,
        bottom: Double = 0.75
    ) = TeacherRegion(
        label = label,
        points = listOf(
            NormalizedImagePoint(left, top),
            NormalizedImagePoint(right, top),
            NormalizedImagePoint(right, bottom),
            NormalizedImagePoint(left, bottom)
        )
    )

    @Test
    fun rasterizesNormalizedLumenPolygonToClassOne() {
        val result = TeacherPolygonMaskRasterizer.rasterize(8, 8, listOf(rectangle("VESSEL_LUMEN")))
        assertTrue(result is TeacherPolygonMaskRasterizer.Result.Success)
        val success = result as TeacherPolygonMaskRasterizer.Result.Success
        assertEquals(8, success.width)
        assertEquals(8, success.height)
        assertEquals(1, success.pixels[3 * 8 + 3].toInt())
        assertEquals(0, success.pixels[0].toInt())
        assertTrue(success.pixels.any { it.toInt() == 1 })
    }

    @Test
    fun lesionPolygonUsesClassTwo() {
        val result = TeacherPolygonMaskRasterizer.rasterize(8, 8, listOf(rectangle("LESION_REGION")))
        assertTrue(result is TeacherPolygonMaskRasterizer.Result.Success)
        val success = result as TeacherPolygonMaskRasterizer.Result.Success
        assertTrue(success.pixels.any { it.toInt() == 2 })
        assertFalse(success.pixels.any { it.toInt() == 1 })
    }

    @Test
    fun rejectsPolylineForSegmentationMask() {
        val line = rectangle("VESSEL_LUMEN").copy(geometry = TeacherRegionGeometry.POLYLINE)
        val result = TeacherPolygonMaskRasterizer.rasterize(8, 8, listOf(line))
        assertEquals(
            "region_0_must_be_polygon",
            (result as TeacherPolygonMaskRasterizer.Result.Rejected).reason
        )
    }

    @Test
    fun rejectsUnknownClassAndInvalidDimensions() {
        val unknown = TeacherPolygonMaskRasterizer.rasterize(8, 8, listOf(rectangle("LAD")))
        assertEquals(
            "region_0_unknown_segmentation_label",
            (unknown as TeacherPolygonMaskRasterizer.Result.Rejected).reason
        )
        val dimensions = TeacherPolygonMaskRasterizer.rasterize(0, 8, listOf(rectangle("VESSEL_LUMEN")))
        assertEquals(
            "invalid_or_oversized_mask_dimensions",
            (dimensions as TeacherPolygonMaskRasterizer.Result.Rejected).reason
        )
    }

    @Test
    fun rejectsCrossClassOverlapInsteadOfSilentlyOverwritingLabels() {
        val result = TeacherPolygonMaskRasterizer.rasterize(
            16,
            16,
            listOf(
                rectangle("VESSEL_LUMEN", 0.1, 0.1, 0.8, 0.8),
                rectangle("LESION_REGION", 0.4, 0.4, 0.9, 0.9)
            )
        )
        assertEquals(
            "cross_class_polygon_overlap",
            (result as TeacherPolygonMaskRasterizer.Result.Rejected).reason
        )
    }

    @Test
    fun rejectsSelfIntersectingPolygon() {
        val bowTie = TeacherRegion(
            label = "VESSEL_LUMEN",
            points = listOf(
                NormalizedImagePoint(0.1, 0.1),
                NormalizedImagePoint(0.9, 0.9),
                NormalizedImagePoint(0.1, 0.9),
                NormalizedImagePoint(0.9, 0.1)
            )
        )
        val result = TeacherPolygonMaskRasterizer.rasterize(16, 16, listOf(bowTie))
        assertTrue(result is TeacherPolygonMaskRasterizer.Result.Rejected)
    }

    @Test
    fun fullFramePolygonCoversAllPixels() {
        val full = TeacherRegion(
            label = "VESSEL_LUMEN",
            points = listOf(
                NormalizedImagePoint(0.0, 0.0),
                NormalizedImagePoint(1.0, 0.0),
                NormalizedImagePoint(1.0, 1.0),
                NormalizedImagePoint(0.0, 1.0)
            )
        )
        val result = TeacherPolygonMaskRasterizer.rasterize(4, 3, listOf(full))
        assertTrue(result is TeacherPolygonMaskRasterizer.Result.Success)
        assertTrue((result as TeacherPolygonMaskRasterizer.Result.Success).pixels.all { it.toInt() == 1 })
    }
}
