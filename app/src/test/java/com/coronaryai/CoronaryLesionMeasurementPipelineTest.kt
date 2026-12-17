package com.coronaryai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CoronaryLesionMeasurementPipelineTest {
    @Test
    fun measuresKnownNarrowingFromSyntheticSegmentationMask() {
        val width = 80
        val height = 40
        val probabilities = FloatArray(width * height)
        // Healthy vessel: seven pixels thick, giving a four-pixel interior
        // distance-transform radius at its centerline after border convention.
        for (x in 2..70) {
            for (y in 12..18) probabilities[y * width + x] = 0.95f
        }
        // A five-sample narrowed segment, three pixels thick.
        for (x in 30..34) {
            for (y in 12..18) probabilities[y * width + x] = 0f
            for (y in 14..16) probabilities[y * width + x] = 0.95f
        }
        val centerline = (5..64).map {
            LesionProfileAnalyzer.PixelPoint(it.toFloat(), 15f)
        }

        val result = CoronaryLesionMeasurementPipeline.analyze(
            vesselProbabilities = probabilities,
            height = height,
            width = width,
            centerline = centerline,
            segmentationThreshold = 0.5f,
            stenosisThresholdPercent = 50f,
            referenceWindow = 5,
            referenceGap = 1
        )

        assertEquals(LesionProfileAnalyzer.Status.LESIONS_FOUND, result.profile.status)
        assertEquals(1, result.profile.lesions.size)
        val lesion = result.profile.lesions.single()
        assertEquals(50f, lesion.maxStenosisPercent, 0.001f)
        assertEquals("Unexpected measured lesion length: ${lesion.lengthPixels}", 4f, lesion.lengthPixels, 0.001f)
        assertEquals(4f, result.radiiPixels[25], 0.001f)
        assertEquals(2f, result.radiiPixels[27], 0.001f)
    }

    @Test
    fun healthySyntheticVesselDoesNotCreateLesion() {
        val width = 80
        val height = 40
        val probabilities = FloatArray(width * height)
        for (x in 2..70) for (y in 12..18) {
            probabilities[y * width + x] = 0.95f
        }
        val centerline = (5..64).map {
            LesionProfileAnalyzer.PixelPoint(it.toFloat(), 15f)
        }

        val result = CoronaryLesionMeasurementPipeline.analyze(
            probabilities, height, width, centerline,
            referenceWindow = 5, referenceGap = 1
        )

        assertEquals(
            LesionProfileAnalyzer.Status.VALID_PROFILE_NO_LESION,
            result.profile.status
        )
        assertTrue(result.profile.lesions.isEmpty())
    }
    @Test
    fun seededPipelineExtractsSimpleVesselAndReturnsConservativeMeasurement() {
        val width = 60
        val height = 24
        val probabilities = FloatArray(width * height)
        for (x in 5..54) for (y in 8..15) {
            probabilities[y * width + x] = 0.95f
        }

        val result = CoronaryLesionMeasurementPipeline.analyzeFromSeed(
            vesselProbabilities = probabilities,
            height = height,
            width = width,
            seedX = 25f,
            seedY = 11f,
            referenceWindow = 5,
            referenceGap = 1
        )

        assertTrue(result.extraction is VesselCenterlineExtractor.Result.Success)
        assertTrue(result.measurement != null)
        assertEquals(
            LesionProfileAnalyzer.Status.VALID_PROFILE_NO_LESION,
            result.measurement!!.profile.status
        )
    }

}
