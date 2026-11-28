package com.coronaryai.domain

/** A pixel-to-mm conversion is valid only for the exact image frame used to calibrate it. */
enum class ImageQuality {
    ACCEPTABLE,
    MOTION_OR_BLUR,
    POOR_CONTRAST,
    OVEREXPOSED_OR_GLARE,
    UNKNOWN
}

enum class MeasurementStatus { ESTIMATED, NOT_REPORTABLE }

enum class MeasurementRejection {
    INVALID_PIXEL_DIAMETER,
    DIFFERENT_FRAME,
    IMAGE_QUALITY_UNACCEPTABLE,
    GEOMETRY_NOT_CONFIRMED,
    INVALID_CALIBRATION
}

data class FrameCalibration(
    val frameId: String,
    val calibration: CalibrationResult,
    val imageGeometryConfirmed: Boolean
)

data class VesselMeasurement(
    val frameId: String,
    val diameterMm: Double?,
    val status: MeasurementStatus,
    val rejection: MeasurementRejection? = null
)

object VesselMeasurementCalculator {
    /**
     * The output is an estimate only. It is withheld unless frame identity,
     * image quality and geometry checks are explicitly confirmed.
     */
    fun calculate(
        vesselPixels: Double,
        measurementFrameId: String,
        frameCalibration: FrameCalibration,
        imageQuality: ImageQuality
    ): VesselMeasurement {
        fun rejected(reason: MeasurementRejection) = VesselMeasurement(
            frameId = measurementFrameId,
            diameterMm = null,
            status = MeasurementStatus.NOT_REPORTABLE,
            rejection = reason
        )

        if (!vesselPixels.isFinite() || vesselPixels <= 0.0) {
            return rejected(MeasurementRejection.INVALID_PIXEL_DIAMETER)
        }
        if (measurementFrameId.isBlank() || frameCalibration.frameId != measurementFrameId) {
            return rejected(MeasurementRejection.DIFFERENT_FRAME)
        }
        if (imageQuality != ImageQuality.ACCEPTABLE) {
            return rejected(MeasurementRejection.IMAGE_QUALITY_UNACCEPTABLE)
        }
        if (!frameCalibration.imageGeometryConfirmed) {
            return rejected(MeasurementRejection.GEOMETRY_NOT_CONFIRMED)
        }

        val scale = frameCalibration.calibration.mmPerPixel
        if (!scale.isFinite() || scale <= 0.0) {
            return rejected(MeasurementRejection.INVALID_CALIBRATION)
        }
        val diameter = vesselPixels * scale
        if (!diameter.isFinite() || diameter <= 0.0) {
            return rejected(MeasurementRejection.INVALID_CALIBRATION)
        }

        return VesselMeasurement(
            frameId = measurementFrameId,
            diameterMm = diameter,
            status = MeasurementStatus.ESTIMATED
        )
    }
}
