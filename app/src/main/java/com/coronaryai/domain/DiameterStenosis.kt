package com.coronaryai.domain

/**
 * Arithmetic estimate of diameter stenosis from two manually reviewed
 * diameter measurements in the same calibrated frame.
 *
 * This is not a clinical diagnosis, lesion classification, or PCI recommendation.
 * No clinical severity thresholds are applied.
 */
enum class DiameterStenosisRejection {
    DIFFERENT_FRAME,
    REFERENCE_NOT_ESTIMATED,
    MINIMUM_LUMEN_NOT_ESTIMATED,
    INVALID_REFERENCE_DIAMETER,
    INVALID_MINIMUM_LUMEN_DIAMETER,
    LUMEN_EXCEEDS_REFERENCE
}

data class DiameterStenosisEstimate(
    val frameId: String,
    val percentage: Double?,
    val status: MeasurementStatus,
    val rejection: DiameterStenosisRejection? = null
)

object DiameterStenosisCalculator {
    /**
     * Calculates (1 - minimum lumen diameter / reference diameter) * 100.
     * Both inputs must be estimated measurements from the exact same frame.
     */
    fun calculate(
        reference: VesselMeasurement,
        minimumLumen: VesselMeasurement
    ): DiameterStenosisEstimate {
        fun rejected(reason: DiameterStenosisRejection) = DiameterStenosisEstimate(
            frameId = minimumLumen.frameId,
            percentage = null,
            status = MeasurementStatus.NOT_REPORTABLE,
            rejection = reason
        )

        if (reference.frameId.isBlank() || minimumLumen.frameId.isBlank() ||
            reference.frameId != minimumLumen.frameId
        ) {
            return rejected(DiameterStenosisRejection.DIFFERENT_FRAME)
        }
        if (reference.status != MeasurementStatus.ESTIMATED) {
            return rejected(DiameterStenosisRejection.REFERENCE_NOT_ESTIMATED)
        }
        if (minimumLumen.status != MeasurementStatus.ESTIMATED) {
            return rejected(DiameterStenosisRejection.MINIMUM_LUMEN_NOT_ESTIMATED)
        }

        val referenceMm = reference.diameterMm
        val lumenMm = minimumLumen.diameterMm
        if (referenceMm == null || !referenceMm.isFinite() || referenceMm <= 0.0) {
            return rejected(DiameterStenosisRejection.INVALID_REFERENCE_DIAMETER)
        }
        if (lumenMm == null || !lumenMm.isFinite() || lumenMm <= 0.0) {
            return rejected(DiameterStenosisRejection.INVALID_MINIMUM_LUMEN_DIAMETER)
        }
        if (lumenMm > referenceMm) {
            return rejected(DiameterStenosisRejection.LUMEN_EXCEEDS_REFERENCE)
        }

        val percentage = ((1.0 - lumenMm / referenceMm) * 100.0).coerceIn(0.0, 100.0)
        return DiameterStenosisEstimate(
            frameId = reference.frameId,
            percentage = percentage,
            status = MeasurementStatus.ESTIMATED
        )
    }
}
