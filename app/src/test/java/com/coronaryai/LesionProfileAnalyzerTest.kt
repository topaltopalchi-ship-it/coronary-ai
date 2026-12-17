package com.coronaryai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LesionProfileAnalyzerTest {
    private fun straightCenterline(size: Int) =
        (0 until size).map { LesionProfileAnalyzer.PixelPoint(it.toFloat(), 0f) }

    @Test
    fun detectsKnownNarrowingAndMeasuresCenterlineLength() {
        val radii = FloatArray(60) { 5f }
        for (i in 25..30) radii[i] = 2f

        val result = LesionProfileAnalyzer.analyze(straightCenterline(60), radii)

        assertEquals(LesionProfileAnalyzer.Status.LESIONS_FOUND, result.status)
        assertEquals(1, result.lesions.size)
        val lesion = result.lesions.single()
        assertEquals(60f, lesion.maxStenosisPercent, 0.001f)
        assertEquals(5f, lesion.lengthPixels, 0.001f)
    }

    @Test
    fun healthyUniformVesselHasNoLesion() {
        val result = LesionProfileAnalyzer.analyze(
            straightCenterline(60),
            FloatArray(60) { 5f }
        )

        assertEquals(LesionProfileAnalyzer.Status.VALID_PROFILE_NO_LESION, result.status)
        assertTrue(result.lesions.isEmpty())
    }

    @Test
    fun calculatesLengthAlongCurvedCenterlineNotStraightChord() {
        val points = (0 until 60).map { i ->
            LesionProfileAnalyzer.PixelPoint(i.toFloat(), if (i in 27..29) 5f else 0f)
        }
        val radii = FloatArray(60) { 5f }
        for (i in 25..30) radii[i] = 2f

        val result = LesionProfileAnalyzer.analyze(points, radii)
        val lesion = result.lesions.single()

        assertTrue(lesion.lengthPixels > 5f)
    }

    @Test
    fun rejectsProfileWithoutEnoughReferenceShoulders() {
        val result = LesionProfileAnalyzer.analyze(
            straightCenterline(20),
            FloatArray(20) { 5f }
        )

        assertEquals(LesionProfileAnalyzer.Status.INSUFFICIENT_REFERENCE, result.status)
        assertTrue(result.lesions.isEmpty())
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsNonFiniteRadius() {
        val radii = FloatArray(60) { 5f }
        radii[20] = Float.NaN
        LesionProfileAnalyzer.analyze(straightCenterline(60), radii)
    }
}
