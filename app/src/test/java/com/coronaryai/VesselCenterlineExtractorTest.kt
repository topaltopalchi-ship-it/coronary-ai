package com.coronaryai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VesselCenterlineExtractorTest {
    @Test
    fun extractsSinglePathFromStraightSyntheticVessel() {
        val width = 60
        val height = 24
        val probabilities = FloatArray(width * height)
        for (x in 5..54) for (y in 8..15) {
            probabilities[y * width + x] = 0.95f
        }

        val result = VesselCenterlineExtractor.extract(
            probabilities, height, width, seedX = 25f, seedY = 11f
        )

        assertTrue(result is VesselCenterlineExtractor.Result.Success)
        val points = (result as VesselCenterlineExtractor.Result.Success).points
        assertTrue(points.size >= 40)
        assertEquals(points.size, points.distinct().size)
        assertTrue(points.all { it.x in 5f..54f && it.y in 8f..15f })
    }

    @Test
    fun rejectsSeedOutsideVesselMask() {
        val probabilities = FloatArray(40 * 20)
        for (x in 5..34) for (y in 7..12) {
            probabilities[y * 40 + x] = 0.95f
        }

        val result = VesselCenterlineExtractor.extract(
            probabilities, 20, 40, seedX = 2f, seedY = 2f
        )

        assertEquals(
            VesselCenterlineExtractor.Failure.INVALID_SEED,
            (result as VesselCenterlineExtractor.Result.Rejected).reason
        )
    }

    @Test
    fun rejectsTinyConnectedComponent() {
        val probabilities = FloatArray(20 * 12)
        probabilities[5 * 20 + 5] = 0.95f
        probabilities[5 * 20 + 6] = 0.95f

        val result = VesselCenterlineExtractor.extract(
            probabilities, 12, 20, seedX = 5f, seedY = 5f
        )

        assertEquals(
            VesselCenterlineExtractor.Failure.COMPONENT_TOO_SMALL,
            (result as VesselCenterlineExtractor.Result.Rejected).reason
        )
    }
}
