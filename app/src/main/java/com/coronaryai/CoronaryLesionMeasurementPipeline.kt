package com.coronaryai

/**
 * Joins the vessel probability map, a supplied ordered centerline, and the
 * geometry-only stenosis profile calculator.
 *
 * This is an integration seam for the future centerline extractor. It does
 * not claim that the current ONNX model can already produce a reliable
 * centerline or a clinically valid stenosis measurement.
 */
object CoronaryLesionMeasurementPipeline {
    data class Measurement(
        val profile: LesionProfileAnalyzer.Result,
        val radiiPixels: FloatArray,
        val segmentationThreshold: Float
    )

    fun analyze(
        vesselProbabilities: FloatArray,
        height: Int,
        width: Int,
        centerline: List<LesionProfileAnalyzer.PixelPoint>,
        segmentationThreshold: Float = 0.5f,
        stenosisThresholdPercent: Float = 50f,
        referenceWindow: Int = 10,
        referenceGap: Int = 3
    ): Measurement {
        val sampled = VesselRadiusSampler.sample(
            probabilities = vesselProbabilities,
            height = height,
            width = width,
            centerline = centerline,
            threshold = segmentationThreshold
        )
        val profile = LesionProfileAnalyzer.analyze(
            centerline = centerline,
            radiiPixels = sampled.radiiPixels,
            thresholdPercent = stenosisThresholdPercent,
            window = referenceWindow,
            gap = referenceGap
        )
        return Measurement(
            profile = profile,
            radiiPixels = sampled.radiiPixels,
            segmentationThreshold = sampled.threshold
        )
    }
}
