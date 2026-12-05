package com.coronaryai.imaging

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ImageQualityAnalyzerInstrumentedTest {

    @Test
    fun bitmapAnalysisFlagsFlatImageAndDoesNotMutateSource() {
        val bitmap = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.GRAY)
        val originalPixel = bitmap.getPixel(0, 0)
        try {
            val result = ImageQualityAnalyzer.analyze(bitmap)
            assertTrue(result.possibleLowContrast)
            assertTrue(result.possibleBlur)
            assertEquals(originalPixel, bitmap.getPixel(0, 0))
            assertEquals(64 * 64, result.sampledPixels)
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun bitmapAnalysisBoundsSamplesForLargeImages() {
        val bitmap = Bitmap.createBitmap(1600, 1200, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.BLACK)
        try {
            val result = ImageQualityAnalyzer.analyze(bitmap)
            assertTrue(result.sampledPixels <= 512 * 512)
            assertTrue(result.sampledPixels > 0)
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun bitmapAnalysisRejectsRecycledBitmap() {
        val bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        bitmap.recycle()
        var rejected = false
        try {
            ImageQualityAnalyzer.analyze(bitmap)
        } catch (_: IllegalArgumentException) {
            rejected = true
        }
        assertTrue(rejected)
    }
}
