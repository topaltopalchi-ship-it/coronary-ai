package com.coronaryai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class StenozPreprocessorTest {
    @Test
    fun normalizesAndReflectPadsBottomAndRightLikeNumpy() {
        val source = floatArrayOf(
            0f, 1f, 2f,
            3f, 4f, 5f
        )

        val prepared = StenozPreprocessor.prepare(source, height = 2, width = 3)

        assertEquals(2, prepared.originalHeight)
        assertEquals(3, prepared.originalWidth)
        assertEquals(16, prepared.paddedHeight)
        assertEquals(16, prepared.paddedWidth)

        // Normalization uses (value - min) / (max - min + 1e-6).
        assertEquals(0f, prepared.values[0], 0f)
        assertEquals(1f / (5f + 1e-6f), prepared.values[1], 1e-7f)
        assertEquals(1f / (5f + 1e-6f), prepared.values[2 * 16 + 2], 1e-7f)

        // NumPy reflect does not repeat the edge: x=3 maps to x=1,
        // and y=2 maps to y=0 for a two-row input.
        assertEquals(prepared.values[1], prepared.values[3], 0f)
        assertEquals(prepared.values[1], prepared.values[2 * 16 + 1], 0f)
    }

    @Test
    fun constantImageBecomesFiniteZeros() {
        val prepared = StenozPreprocessor.prepare(
            floatArrayOf(77f, 77f, 77f, 77f),
            height = 2,
            width = 2
        )

        assertEquals(16 * 16, prepared.values.size)
        prepared.values.forEach { assertEquals(0f, it, 0f) }
    }

    @Test
    fun cropRestoresOriginalWidthAndHeight() {
        val prepared = StenozPreprocessor.prepare(
            floatArrayOf(0f, 1f, 2f, 3f, 4f, 5f),
            height = 2,
            width = 3
        )
        val padded = FloatArray(16 * 16) { it.toFloat() }

        val cropped = StenozPreprocessor.cropToOriginal(padded, prepared)

        assertEquals(6, cropped.size)
        assertEquals(0f, cropped[0], 0f)
        assertEquals(1f, cropped[1], 0f)
        assertEquals(2f, cropped[2], 0f)
        assertEquals(16f, cropped[3], 0f)
        assertEquals(17f, cropped[4], 0f)
        assertEquals(18f, cropped[5], 0f)
    }

    @Test
    fun rejectsWrongPixelCount() {
        assertThrows(IllegalArgumentException::class.java) {
            StenozPreprocessor.prepare(floatArrayOf(1f, 2f), height = 2, width = 2)
        }
    }

    @Test
    fun rejectsNonFinitePixels() {
        assertThrows(IllegalArgumentException::class.java) {
            StenozPreprocessor.prepare(
                floatArrayOf(1f, Float.NaN),
                height = 1,
                width = 2
            )
        }
    }
}
