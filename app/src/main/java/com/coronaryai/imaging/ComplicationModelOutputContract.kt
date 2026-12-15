package com.coronaryai.imaging

/**
 * Research-only contract for interpreting a future multi-label complication model output.
 *
 * The model must provide calibrated per-class probabilities and matching calibration
 * provenance. This class only flags outputs for specialist review; it cannot localize
 * a finding, establish a diagnosis, or replace the frame-evidence requirements.
 */
enum class ComplicationModelLabel {
    DISSECTION,
    PERFORATION,
    MYOCARDIAL_BRIDGE
}

data class ComplicationClassProbability(
    val label: ComplicationModelLabel,
    val probability: Double
)

data class ComplicationProbabilityThreshold(
    val label: ComplicationModelLabel,
    val threshold: Double,
    val modelId: String,
    val modelVersion: String,
    val calibrationId: String,
    val validationCohortId: String
)

enum class ComplicationModelOutputStatus {
    REVIEW_FLAGS_AVAILABLE,
    NO_REVIEW_FLAGS_ABOVE_THRESHOLD,
    INVALID_OUTPUT
}

data class ComplicationReviewFlag(
    val label: ComplicationModelLabel,
    val probability: Double,
    val threshold: Double
)

data class ComplicationModelOutputAssessment(
    val status: ComplicationModelOutputStatus,
    val flags: List<ComplicationReviewFlag>,
    val issues: List<String>,
    val researchOnly: Boolean = true,
    val clinicalDiagnosisEstablished: Boolean = false,
    /** No flag is not evidence that the complication is absent. */
    val negativeFindingEstablished: Boolean = false,
    /** Every flag still requires frame-level localization and specialist review. */
    val localizationEstablished: Boolean = false
)

object ComplicationModelOutputContract {
    private val requiredLabels = ComplicationModelLabel.entries.toSet()

    fun assess(
        modelId: String,
        modelVersion: String,
        probabilities: List<ComplicationClassProbability>,
        thresholds: List<ComplicationProbabilityThreshold>
    ): ComplicationModelOutputAssessment {
        val issues = mutableListOf<String>()
        if (modelId.isBlank() || modelVersion.isBlank()) {
            issues += "Model identity and version are required."
        }
        if (probabilities.map { it.label }.toSet() != requiredLabels ||
            probabilities.size != requiredLabels.size
        ) {
            issues += "Exactly one probability for each supported complication is required."
        }
        if (probabilities.any { !it.probability.isFinite() || it.probability !in 0.0..1.0 }) {
            issues += "Every model output must be a finite probability in 0..1."
        }
        if (thresholds.map { it.label }.toSet() != requiredLabels ||
            thresholds.size != requiredLabels.size
        ) {
            issues += "Exactly one calibrated threshold for each complication is required."
        }
        if (thresholds.any {
                !it.threshold.isFinite() || it.threshold !in 0.0..1.0 ||
                    it.modelId != modelId || it.modelVersion != modelVersion ||
                    it.calibrationId.isBlank() || it.validationCohortId.isBlank()
            }
        ) {
            issues += "Thresholds must be valid and bound to this model, version, calibration, and validation cohort."
        }
        if (thresholds.map { it.calibrationId }.distinct().size > 1 ||
            thresholds.map { it.validationCohortId }.distinct().size > 1
        ) {
            issues += "All thresholds must share one calibration and validation cohort."
        }

        if (issues.isNotEmpty()) {
            return ComplicationModelOutputAssessment(
                status = ComplicationModelOutputStatus.INVALID_OUTPUT,
                flags = emptyList(),
                issues = issues
            )
        }

        val thresholdByLabel = thresholds.associateBy { it.label }
        val flags = probabilities.mapNotNull { item ->
            val threshold = checkNotNull(thresholdByLabel[item.label]).threshold
            if (item.probability >= threshold) {
                ComplicationReviewFlag(item.label, item.probability, threshold)
            } else null
        }

        return ComplicationModelOutputAssessment(
            status = if (flags.isEmpty()) {
                ComplicationModelOutputStatus.NO_REVIEW_FLAGS_ABOVE_THRESHOLD
            } else {
                ComplicationModelOutputStatus.REVIEW_FLAGS_AVAILABLE
            },
            flags = flags,
            issues = emptyList()
        )
    }
}
