package com.coronaryai.imaging

import kotlin.math.hypot

/**
 * Calibration provenance for one image frame and a local vessel-plane region.
 * No scale is inferred from DICOM Pixel Spacing, screen dimensions, or camera resolution.
 * This is a fail-closed engineering contract, not a validated QCA calibration algorithm.
 */
enum class MetricCalibrationMethod { SAME_PLANE_REFERENCE_OBJECT, VALIDATED_SYSTEM_GEOMETRY }
enum class MetricCalibrationReview { PENDING, APPROVED, REJECTED }

data class MetricCalibration(
    val calibrationId: String,
    val sourceFrameId: String,
    val imageWidth: Int,
    val imageHeight: Int,
    val millimetersPerPixelX: Double,
    val millimetersPerPixelY: Double,
    val method: MetricCalibrationMethod,
    val review: MetricCalibrationReview,
    val evidenceReference: String?,
    val reviewerReference: String?,
    val vesselPlaneMatchConfirmed: Boolean,
    val localRegionDescription: String,
    val uncertaintyPercent: Double?
) {
    init {
        require(calibrationId.isNotBlank()) { "Calibration ID is required." }
        require(sourceFrameId.isNotBlank()) { "Source frame ID is required." }
        require(imageWidth > 1 && imageHeight > 1) { "Calibration image dimensions are invalid." }
        require(millimetersPerPixelX.isFinite() && millimetersPerPixelX > 0.0) {
            "Horizontal millimetres-per-pixel must be finite and positive."
        }
        require(millimetersPerPixelY.isFinite() && millimetersPerPixelY > 0.0) {
            "Vertical millimetres-per-pixel must be finite and positive."
        }
        require(localRegionDescription.isNotBlank()) { "A local calibration region is required." }
        require(uncertaintyPercent == null || (uncertaintyPercent.isFinite() && uncertaintyPercent >= 0.0)) {
            "Calibration uncertainty must be finite and non-negative when supplied."
        }
    }

    val isUsableForResearchMeasurement: Boolean
        get() = review == MetricCalibrationReview.APPROVED &&
            vesselPlaneMatchConfirmed &&
            !evidenceReference.isNullOrBlank() &&
            !reviewerReference.isNullOrBlank()

    /** Returns null unless the calibration is approved and both points are in-frame. */
    fun measureDistance(
        startXPixel: Double,
        startYPixel: Double,
        endXPixel: Double,
        endYPixel: Double
    ): MetricDistance? {
        if (!isUsableForResearchMeasurement) return null
        val coordinates = listOf(startXPixel, startYPixel, endXPixel, endYPixel)
        if (coordinates.any { !it.isFinite() }) return null
        if (startXPixel !in 0.0..(imageWidth - 1).toDouble() ||
            endXPixel !in 0.0..(imageWidth - 1).toDouble() ||
            startYPixel !in 0.0..(imageHeight - 1).toDouble() ||
            endYPixel !in 0.0..(imageHeight - 1).toDouble()
        ) return null

        val dxMm = (endXPixel - startXPixel) * millimetersPerPixelX
        val dyMm = (endYPixel - startYPixel) * millimetersPerPixelY
        val distance = hypot(dxMm, dyMm)
        if (!distance.isFinite()) return null
        return MetricDistance(distance, calibrationId, sourceFrameId, uncertaintyPercent, researchOnly = true)
    }
}

data class MetricDistance(
    val valueMillimeters: Double,
    val calibrationId: String,
    val sourceFrameId: String,
    val uncertaintyPercent: Double?,
    val researchOnly: Boolean
) {
    init {
        require(valueMillimeters.isFinite() && valueMillimeters >= 0.0)
        require(calibrationId.isNotBlank() && sourceFrameId.isNotBlank())
        require(researchOnly) { "Image-derived measurements remain research-only." }
    }
}
