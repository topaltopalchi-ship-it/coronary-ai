package com.coronaryai.imaging

import org.junit.Assert.*
import org.junit.Test

class FrameCoordinateTransformTest {
    @Test
    fun mapsSourcePixelsThroughCenteredLetterbox() {
        val transform = FrameCoordinateTransform(
            sourceWidth = 4,
            sourceHeight = 3,
            modelInputWidth = 8,
            modelInputHeight = 8,
            scaledContentWidth = 8,
            scaledContentHeight = 6,
            paddingLeft = 0,
            paddingTop = 1
        )
        assertNotNull(transform.sourceToOutputPixel(0, 0, 8, 8))
        assertNotNull(transform.sourceToOutputPixel(3, 2, 8, 8))
        assertNull(transform.sourceToOutputPixel(-1, 0, 8, 8))
        assertNull(transform.sourceToOutputPixel(0, 0, 0, 8))
    }

    @Test
    fun projectsModelMaskBackToOriginalFrameAndPreservesLumenClass() {
        val transform = FrameCoordinateTransform(
            sourceWidth = 4,
            sourceHeight = 3,
            modelInputWidth = 8,
            modelInputHeight = 8,
            scaledContentWidth = 8,
            scaledContentHeight = 6,
            paddingLeft = 0,
            paddingTop = 1
        )
        val provenance = FrameProvenance(
            sourceId = "synthetic-letterbox",
            frameIndex = 3,
            timestampMillis = 100,
            sourceKind = "LOCAL_TEST",
            originalWidth = 4,
            originalHeight = 3,
            rotationDegrees = 0,
            preprocessingTransform = transform
        )
        val classes = IntArray(8 * 8)
        // Black letterbox rows remain background; the image content is vessel lumen.
        for (y in 1..6) for (x in 0..7) classes[y * 8 + x] = 1
        val modelMask = SpatialSegmentationMask(
            width = 8,
            height = 8,
            classCount = 2,
            classIndexByPixel = classes,
            provenance = provenance
        )

        val sourceMask = modelMask.projectToSourceFrame()
        assertNotNull(sourceMask)
        assertEquals(4, sourceMask!!.width)
        assertEquals(3, sourceMask.height)
        assertArrayEquals(IntArray(12) { 1 }, sourceMask.classIndexByPixel)
        assertNull(sourceMask.provenance.preprocessingTransform)
        assertEquals(provenance.sourceId, sourceMask.provenance.sourceId)
    }

    @Test
    fun refusesToAssumeSourceGeometryWhenTransformIsMissing() {
        val mask = SpatialSegmentationMask(
            width = 8,
            height = 8,
            classCount = 2,
            classIndexByPixel = IntArray(64),
            provenance = FrameProvenance(
                sourceId = "unknown-transform",
                frameIndex = 0,
                timestampMillis = null,
                sourceKind = "LOCAL_TEST",
                originalWidth = 4,
                originalHeight = 3,
                rotationDegrees = 0
            )
        )
        assertNull(mask.projectToSourceFrame())
    }

    @Test
    fun rejectsTransformThatDisagreesWithSourceProvenance() {
        val transform = FrameCoordinateTransform(
            sourceWidth = 5,
            sourceHeight = 3,
            modelInputWidth = 8,
            modelInputHeight = 8,
            scaledContentWidth = 8,
            scaledContentHeight = 5,
            paddingLeft = 0,
            paddingTop = 1
        )
        val mask = SpatialSegmentationMask(
            width = 8,
            height = 8,
            classCount = 2,
            classIndexByPixel = IntArray(64),
            provenance = FrameProvenance(
                sourceId = "mismatch",
                frameIndex = 0,
                timestampMillis = null,
                sourceKind = "LOCAL_TEST",
                originalWidth = 4,
                originalHeight = 3,
                rotationDegrees = 0,
                preprocessingTransform = transform
            )
        )
        assertNull(mask.projectToSourceFrame())
    }
}
