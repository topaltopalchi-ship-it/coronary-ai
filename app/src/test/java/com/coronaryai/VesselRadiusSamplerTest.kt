package com.coronaryai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class VesselRadiusSamplerTest {
    @Test
    fun samplesRadiusFromKnownRectangularVesselMask() {
        val width = 30
        val height = 15
        val mask = FloatArray(width * height)
        for (y in 5..9) {
            for (x in 3..26) mask[y * width + x] = 0.95f
        }
        val centerline = listOf(
            LesionProfileAnalyzer.PixelPoint(10f, 7f),
            LesionProfileAnalyzer.PixelPoint(15f, 7f),
            LesionProfileAnalyzer.PixelPoint(20f, 7f)
        )

        val result = VesselRadiusSampler.sample(mask, height, width, centerline)

        result.radiiPixels.forEach { assertEquals(3f, it, 0.001f) }
        assertEquals(0.5f, result.threshold, 0f)
    }

    @Test
    fun respectsCustomProbabilityThreshold() {
        val width = 20
        val height = 12
        val mask = FloatArray(width * height)
        for (y in 3..8) {
            for (x in 2..17) mask[y * width + x] = 0.7f
        }
        val centerline = listOf(LesionProfileAnalyzer.PixelPoint(10f, 5f))

        val result = VesselRadiusSampler.sample(
            mask, height, width, centerline, threshold = 0.6f
        )
        assertEquals(4f, result.radiiPixels.single(), 0.001f)

        assertThrows(IllegalArgumentException::class.java) {
            // The centerline is not inside the mask at this stricter threshold.
            VesselRadiusSampler.sample(mask, height, width, centerline, threshold = 0.8f)
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsCenterlineOutsideVesselMask() {
        val mask = FloatArray(20 * 12)
        for (y in 3..8) for (x in 2..17) mask[y * 20 + x] = 0.9f
        VesselRadiusSampler.sample(
            mask, 12, 20,
            listOf(LesionProfileAnalyzer.PixelPoint(1f, 5f))
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsNonFiniteProbabilities() {
        val mask = FloatArray(20 * 12) { 0.9f }
        mask[10] = Float.NaN
        VesselRadiusSampler.sample(
            mask, 12, 20,
            listOf(LesionProfileAnalyzer.PixelPoint(10f, 5f))
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsCenterlineOutsideImage() {
        val mask = FloatArray(20 * 12) { 0.9f }
        VesselRadiusSampler.sample(
            mask, 12, 20,
            listOf(LesionProfileAnalyzer.PixelPoint(20f, 5f))
        )
    }
}
