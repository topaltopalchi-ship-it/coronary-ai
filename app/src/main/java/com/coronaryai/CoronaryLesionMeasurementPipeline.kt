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
    data class SeededMeasurement(
        val extraction: VesselCenterlineExtractor.Result,
        val measurement: Measurement?
    )

    /**
     * Full geometry path for a single unbranched seeded component. Branched
     * or ambiguous components return a rejected extraction and no measurement.
     */
    fun analyzeFromSeed(
        vesselProbabilities: FloatArray,
        height: Int,
        width: Int,
        seedX: Float,
        seedY: Float,
        segmentationThreshold: Float = 0.5f,
        stenosisThresholdPercent: Float = 50f,
        referenceWindow: Int = 10,
        referenceGap: Int = 3
    ): SeededMeasurement {
        val extraction = VesselCenterlineExtractor.extract(
            probabilities = vesselProbabilities,
            height = height,
            width = width,
            seedX = seedX,
            seedY = seedY,
            threshold = segmentationThreshold
        )
        val measurement = when (extraction) {
            is VesselCenterlineExtractor.Result.Success -> analyze(
                vesselProbabilities = vesselProbabilities,
                height = height,
                width = width,
                centerline = extraction.points,
                segmentationThreshold = segmentationThreshold,
                stenosisThresholdPercent = stenosisThresholdPercent,
                referenceWindow = referenceWindow,
                referenceGap = referenceGap
            )
            is VesselCenterlineExtractor.Result.Rejected -> null
        }
        return SeededMeasurement(extraction, measurement)
    }

}
