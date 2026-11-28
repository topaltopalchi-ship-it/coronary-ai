package com.coronaryai.imaging

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageQualityAnalyzerTest {

    @Test
    fun flatImageReportsLowContrastAndPossibleBlur() {
        val pixels = IntArray(64 * 64) { 0xFF777777.toInt() }
        val result = ImageQualityAnalyzer.analyze(64, 64, pixels)

        assertTrue(result.possibleLowContrast)
        assertTrue(result.possibleBlur)
        assertFalse(result.possibleGlare)
        assertEquals(0.0, result.luminanceStandardDeviation, 0.001)
    }

    @Test
    fun checkerboardHasHighLocalEdgeEnergy() {
        val pixels = IntArray(64 * 64) { index ->
            val x = index % 64
            val y = index / 64
            if ((x + y) % 2 == 0) 0xFFFFFFFF.toInt() else 0xFF000000.toInt()
        }
        val result = ImageQualityAnalyzer.analyze(64, 64, pixels)

        assertFalse(result.possibleLowContrast)
        assertTrue(result.laplacianVariance > 35.0)
        assertTrue(result.possibleGlare)
    }

    @Test
    fun brightUniformImageReportsPossibleGlare() {
        val pixels = IntArray(40 * 40) { 0xFFFFFFFF.toInt() }
        val result = ImageQualityAnalyzer.analyze(40, 40, pixels)

        assertTrue(result.possibleGlare)
        assertTrue(result.possibleLowContrast)
        assertTrue(result.possibleBlur)
    }

    @Test
    fun rejectsMismatchedDimensionsAndTooSmallImages() {
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            ImageQualityAnalyzer.analyze(4, 4, IntArray(15))
        }
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            ImageQualityAnalyzer.analyze(2, 4, IntArray(8))
        }
    }

    @Test
    fun largeImageSamplingIsBounded() {
        val width = 2_000
        val height = 1_500
        val pixels = IntArray(width * height) { 0xFF777777.toInt() }
        val result = ImageQualityAnalyzer.analyze(width, height, pixels)

        assertTrue(result.sampledPixels <= 512 * 512)
    }
}
