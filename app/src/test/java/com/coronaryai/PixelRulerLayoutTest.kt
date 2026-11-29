package com.coronaryai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Test

class PixelRulerLayoutTest {
    @Test
    fun fitCenterPreservesAspectRatioAndCentersImage() {
        val layout = PixelRulerLayout.fitCenter(400f, 300f, 800, 400)!!
        assertEquals(0f, layout.left, 0f)
        assertEquals(50f, layout.top, 0f)
        assertEquals(400f, layout.width, 0f)
        assertEquals(200f, layout.height, 0f)
    }

    @Test
    fun touchOutsideDisplayedImageIsRejected() {
        val layout = PixelRulerLayout.fitCenter(300f, 300f, 600, 300)!!
        assertNull(layout.mapTouch(10f, 20f))
        assertNull(layout.mapTouch(150f, 260f))
    }

    @Test
    fun touchCoordinatesMapBackToSourceAndRoundTrip() {
        val layout = PixelRulerLayout.fitCenter(300f, 300f, 600, 300)!!
        val source = layout.mapTouch(150f, 150f)!!
        assertEquals(300f, source.x, 0.01f)
        assertEquals(150f, source.y, 0.01f)
        val canvas = layout.toCanvas(source)
        assertEquals(150f, canvas.x, 0.01f)
        assertEquals(150f, canvas.y, 0.01f)
    }

    @Test
    fun rulerDistanceUsesSourceImagePixels() {
        val distance = PixelRulerPoint(10f, 20f).distanceTo(PixelRulerPoint(13f, 24f))
        assertEquals(5.0, distance, 0.000001)
    }

    @Test
    fun identicalPointsHaveZeroDistance() {
        assertEquals(0.0, PixelRulerPoint(25f, 25f).distanceTo(PixelRulerPoint(25f, 25f)), 0.0)
    }

    @Test
    fun invalidCanvasDimensionsReturnNull() {
        assertNull(PixelRulerLayout.fitCenter(0f, 100f, 10, 10))
        assertNull(PixelRulerLayout.fitCenter(Float.NaN, 100f, 10, 10))
    }

    @Test
    fun boundaryTouchMapsToValidSourcePixel() {
        val layout = PixelRulerLayout.fitCenter(200f, 100f, 400, 200)!!
        val point = layout.mapTouch(200f, 100f)
        assertNotNull(point)
        assertEquals(399f, point!!.x, 0f)
        assertEquals(199f, point.y, 0f)
    }
}
