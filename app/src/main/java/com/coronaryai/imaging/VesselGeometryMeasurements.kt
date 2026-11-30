package com.coronaryai.imaging

/**
 * Converts already-reviewed vessel boundary/centerline coordinates into metric research measurements.
 * This class does not detect vessels, select reference segments, or recommend a stent.
 */
data class VesselEdgePair(
    val firstXPixel: Double,
    val firstYPixel: Double,
    val secondXPixel: Double,
    val secondYPixel: Double,
    /** Index of the reviewed centerline point corresponding to this cross-section. */
    val centerlineIndex: Int? = null
)

data class VesselCenterlinePoint(val xPixel: Double, val yPixel: Double)

data class VesselGeometryInput(
    val calibration: MetricCalibration,
    val referenceDiameterPairs: List<VesselEdgePair>,
    val lesionLumenDiameterPairs: List<VesselEdgePair>,
    /** Centerline restricted to the lesion extent; used only for lesion-length calculation. */
    val lesionCenterline: List<VesselCenterlinePoint>,
    /** Full vessel centerline, preserving global indices for perpendicularity checks. */
    val vesselCenterline: List<VesselCenterlinePoint> = lesionCenterline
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
    /** Maximum deviation from a true perpendicular cross-section. */
    const val MAX_CROSS_SECTION_DEVIATION_DEGREES = 20.0

    private val maximumAbsoluteDotProductRatio: Double
        get() = kotlin.math.sin(Math.toRadians(MAX_CROSS_SECTION_DEVIATION_DEGREES))

    /**
     * Confirms that each measured diameter is tied to a centerline point and its
     * edge-to-edge vector is perpendicular to the local centerline tangent in mm space.
     * Pixel-space angles are not used because calibration may be anisotropic.
     */
    private fun crossSectionIsPerpendicular(
        pair: VesselEdgePair,
        centerline: List<VesselCenterlinePoint>,
        calibration: MetricCalibration
    ): Boolean {
        val index = pair.centerlineIndex ?: return false
        if (index !in centerline.indices) return false
        val tangentStart = centerline[if (index == 0) 0 else index - 1]
        val tangentEnd = centerline[if (index == centerline.lastIndex) index else index + 1]
        val tangentX = (tangentEnd.xPixel - tangentStart.xPixel) * calibration.millimetersPerPixelX
        val tangentY = (tangentEnd.yPixel - tangentStart.yPixel) * calibration.millimetersPerPixelY
        val edgeX = (pair.secondXPixel - pair.firstXPixel) * calibration.millimetersPerPixelX
        val edgeY = (pair.secondYPixel - pair.firstYPixel) * calibration.millimetersPerPixelY
        val tangentLength = kotlin.math.hypot(tangentX, tangentY)
        val edgeLength = kotlin.math.hypot(edgeX, edgeY)
        if (!tangentLength.isFinite() || !edgeLength.isFinite() ||
            tangentLength <= 0.0 || edgeLength <= 0.0
        ) return false
        val normalizedDot = kotlin.math.abs(tangentX * edgeX + tangentY * edgeY) /
            (tangentLength * edgeLength)
        return normalizedDot.isFinite() && normalizedDot <= maximumAbsoluteDotProductRatio
    }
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
            input.lesionCenterline.size < 2 ||
            input.vesselCenterline.size < 2
        ) return null

        val allCrossSections = input.referenceDiameterPairs + input.lesionLumenDiameterPairs
        if (allCrossSections.any { pair ->
                !crossSectionIsPerpendicular(pair, input.vesselCenterline, calibration)
            }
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
