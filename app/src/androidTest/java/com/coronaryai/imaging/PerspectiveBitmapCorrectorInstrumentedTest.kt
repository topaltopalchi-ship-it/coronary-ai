package com.coronaryai.imaging

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PerspectiveBitmapCorrectorInstrumentedTest {

    @Test
    fun correctsAxisAlignedRectangleAndPreservesPixels() {
        val source = Bitmap.createBitmap(200, 100, Bitmap.Config.ARGB_8888)
        source.eraseColor(Color.RED)
        val corners = ImageQuad(
            Point2D(0.0, 0.0),
            Point2D(199.0, 0.0),
            Point2D(199.0, 99.0),
            Point2D(0.0, 99.0)
        )

        val result = PerspectiveBitmapCorrector.correct(source, corners)
        try {
            assertEquals(199, result.outputWidth)
            assertEquals(99, result.outputHeight)
            assertEquals(Color.RED, result.bitmap.getPixel(50, 50))
        } finally {
            result.bitmap.recycle()
            source.recycle()
        }
    }

    @Test
    fun boundsOutputDimensionsAndRejectsCornersOutsideImage() {
        val source = Bitmap.createBitmap(5000, 5000, Bitmap.Config.ARGB_8888)
        val largeCorners = ImageQuad(
            Point2D(0.0, 0.0),
            Point2D(4999.0, 0.0),
            Point2D(4999.0, 4999.0),
            Point2D(0.0, 4999.0)
        )
        val result = PerspectiveBitmapCorrector.correct(source, largeCorners)
        try {
            assertTrue(result.outputWidth <= PerspectiveBitmapCorrector.DEFAULT_MAX_DIMENSION)
            assertTrue(result.outputHeight <= PerspectiveBitmapCorrector.DEFAULT_MAX_DIMENSION)
        } finally {
            result.bitmap.recycle()
        }

        var rejected = false
        try {
            PerspectiveBitmapCorrector.correct(
                source,
                ImageQuad(
                    Point2D(-1.0, 0.0),
                    Point2D(100.0, 0.0),
                    Point2D(100.0, 100.0),
                    Point2D(0.0, 100.0)
                )
            )
        } catch (_: IllegalArgumentException) {
            rejected = true
        } finally {
            source.recycle()
        }
        assertTrue(rejected)
    }
}
