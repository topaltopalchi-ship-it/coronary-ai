package com.coronaryai.imaging

/**
 * Converts already-reviewed vessel boundary/centerline coordinates into metric research measurements.
 * This class does not detect vessels, select reference segments, or recommend a stent.
 */
data class VesselEdgePair(
    val firstXPixel: Double,
    val firstYPixel: Double,
    val secondXPixel: Double,
    val secondYPixel: Double
)

data class VesselCenterlinePoint(val xPixel: Double, val yPixel: Double)

data class VesselGeometryInput(
    val calibration: MetricCalibration,
    val referenceDiameterPairs: List<VesselEdgePair>,
    val lesionLumenDiameterPairs: List<VesselEdgePair>,
    val lesionCenterline: List<VesselCenterlinePoint>
)

data class VesselGeometryResult(
    val referenceDiameterMillimeters: Double,
    val minimumLumenDiameterMillimeters: Double,
    val diameterStenosisPercent: Double,
    val lesionLengthMillimeters: Double,
    val calibrationId: String,
    val sourceFrameId: String,
    val researchOnly: Boolean
) {
    init {
        require(referenceDiameterMillimeters.isFinite() && referenceDiameterMillimeters > 0.0)
        require(minimumLumenDiameterMillimeters.isFinite() && minimumLumenDiameterMillimeters > 0.0)
        require(diameterStenosisPercent.isFinite() && diameterStenosisPercent in 0.0..100.0)
        require(lesionLengthMillimeters.isFinite() && lesionLengthMillimeters > 0.0)
        require(calibrationId.isNotBlank() && sourceFrameId.isNotBlank())
        require(researchOnly) { "Image-derived vessel measurements remain research-only." }
    }
}

object VesselGeometryMeasurements {
    /**
     * Requires at least two explicitly selected reference cross-sections, one lesion lumen
     * cross-section, and a reviewed centerline with at least two points.
     * Returns null on invalid geometry or unusable calibration; never guesses missing values.
     */
    fun calculate(input: VesselGeometryInput): VesselGeometryResult? {
        val calibration = input.calibration
        if (!calibration.isUsableForResearchMeasurement) return null
        if (input.referenceDiameterPairs.size < 2 ||
            input.lesionLumenDiameterPairs.isEmpty() ||
            input.lesionCenterline.size < 2
        ) return null

        val referenceDiameters = input.referenceDiameterPairs.map { pair ->
            calibration.measureDistance(
                pair.firstXPixel, pair.firstYPixel, pair.secondXPixel, pair.secondYPixel
            )?.valueMillimeters ?: return null
        }
        val lumenDiameters = input.lesionLumenDiameterPairs.map { pair ->
            calibration.measureDistance(
                pair.firstXPixel, pair.firstYPixel, pair.secondXPixel, pair.secondYPixel
            )?.valueMillimeters ?: return null
        }
        if (referenceDiameters.any { it <= 0.0 } || lumenDiameters.any { it <= 0.0 }) return null

        val referenceDiameter = referenceDiameters.average()
        val minimumLumenDiameter = lumenDiameters.minOrNull() ?: return null
        if (!referenceDiameter.isFinite() || referenceDiameter <= 0.0 ||
            !minimumLumenDiameter.isFinite() || minimumLumenDiameter > referenceDiameter
        ) return null

        var lesionLength = 0.0
        for (index in 0 until input.lesionCenterline.lastIndex) {
            val first = input.lesionCenterline[index]
            val second = input.lesionCenterline[index + 1]
            val segmentLength = calibration.measureDistance(
                first.xPixel, first.yPixel, second.xPixel, second.yPixel
            )?.valueMillimeters ?: return null
            lesionLength += segmentLength
        }
        if (!lesionLength.isFinite() || lesionLength <= 0.0) return null

        val stenosisPercent = (1.0 - minimumLumenDiameter / referenceDiameter) * 100.0
        if (!stenosisPercent.isFinite() || stenosisPercent !in 0.0..100.0) return null

        return VesselGeometryResult(
            referenceDiameterMillimeters = referenceDiameter,
            minimumLumenDiameterMillimeters = minimumLumenDiameter,
            diameterStenosisPercent = stenosisPercent,
            lesionLengthMillimeters = lesionLength,
            calibrationId = calibration.calibrationId,
            sourceFrameId = calibration.sourceFrameId,
            researchOnly = true
        )
    }
}
