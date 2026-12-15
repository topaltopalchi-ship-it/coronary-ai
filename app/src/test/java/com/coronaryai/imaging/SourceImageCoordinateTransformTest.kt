package com.coronaryai.imaging

import org.junit.Assert.*
import org.junit.Test

class SourceImageCoordinateTransformTest {
    @Test
    fun mapsPixelCentersAcrossAspectPreservingResize() {
        val transform = SourceImageCoordinateTransform(
            sourceImageWidth = 4000,
            sourceImageHeight = 3000,
            decodedFrameWidth = 2000,
            decodedFrameHeight = 1500
        )
        assertTrue(transform.preservesAspectRatio)
        assertEquals(0 to 0, transform.sourceToFramePixel(0, 0))
        assertEquals(1999 to 1499, transform.sourceToFramePixel(3999, 2999))
        assertNull(transform.sourceToFramePixel(-1, 0))
        assertNull(transform.sourceToFramePixel(0, 3000))
    }

    @Test
    fun rejectsAspectRatioMismatchInsteadOfInventingCropOrRotation() {
        val transform = SourceImageCoordinateTransform(
            sourceImageWidth = 4000,
            sourceImageHeight = 3000,
            decodedFrameWidth = 1500,
            decodedFrameHeight = 2000
        )
        assertFalse(transform.preservesAspectRatio)
        assertNull(transform.sourceToFramePixel(100, 100))
    }

    @Test
    fun acceptsAspectRatioDifferenceCausedOnlyByIntegerResizeRounding() {
        val transform = SourceImageCoordinateTransform(
            sourceImageWidth = 4001,
            sourceImageHeight = 3000,
            decodedFrameWidth = 2048,
            decodedFrameHeight = 1535
        )
        assertTrue(transform.preservesAspectRatio)
        assertNotNull(transform.sourceToFramePixel(4000, 2999))
    }

    @Test
    fun supportsIdentityTransform() {
        val transform = SourceImageCoordinateTransform(640, 480, 640, 480)
        assertEquals(123 to 234, transform.sourceToFramePixel(123, 234))
    }
}
