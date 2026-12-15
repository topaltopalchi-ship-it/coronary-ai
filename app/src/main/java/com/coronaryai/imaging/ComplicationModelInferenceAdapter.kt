package com.coronaryai.imaging

/** Declares whether a classifier tensor contains probabilities or independent logits. */
enum class ComplicationTensorSemantics {
    PROBABILITIES,
    INDEPENDENT_LOGITS
}

enum class ComplicationInferenceStatus {
    REVIEW_FLAGS_AVAILABLE,
    NO_REVIEW_FLAGS_ABOVE_THRESHOLD,
    MODEL_NOT_READY,
    INVALID_MODEL_OUTPUT
}

data class ComplicationInferenceAssessment(
    val status: ComplicationInferenceStatus,
    val inference: LocalInferenceResult,
    val assessment: ComplicationModelOutputAssessment?,
    val issues: List<String>,
    val researchOnly: Boolean = true,
    val clinicalDiagnosisEstablished: Boolean = false
)

/**
 * Adapts the existing offline TensorFlow Lite runtime to the complication review contract.
 *
 * Expected output is one flat vector [1,3] with an explicitly declared channel order.
 * Independent logits are sigmoid-transformed; probabilities are range-checked as-is.
 * The caller must supply thresholds from the exact model's calibration/validation record.
 */
object ComplicationModelInferenceAdapter {
    fun assess(
        inference: LocalInferenceResult,
        semantics: ComplicationTensorSemantics,
        outputChannelOrder: List<ComplicationModelLabel>,
        thresholds: List<ComplicationProbabilityThreshold>
    ): ComplicationInferenceAssessment {
        if (inference.status != LocalInferenceStatus.OUTPUT_AVAILABLE) {
            return ComplicationInferenceAssessment(
                status = ComplicationInferenceStatus.MODEL_NOT_READY,
                inference = inference,
                assessment = null,
                issues = listOf(inference.error ?: "A valid local model output is unavailable.")
            )
        }
        val expectedLabels = ComplicationModelLabel.entries.toSet()
        if (inference.outputShape != listOf(1, expectedLabels.size) ||
            inference.outputTensor.size != expectedLabels.size
        ) {
            return invalid(inference, "Expected exactly one [1,3] output tensor.")
        }
        if (outputChannelOrder.size != expectedLabels.size ||
            outputChannelOrder.toSet() != expectedLabels
        ) {
            return invalid(inference, "Output channel order must explicitly map each supported complication exactly once.")
        }
        if (inference.outputTensor.any { !it.isFinite() }) {
            return invalid(inference, "Model output contains a non-finite value.")
        }

        val probabilities = inference.outputTensor.mapIndexed { index, raw ->
            val probability = when (semantics) {
                ComplicationTensorSemantics.PROBABILITIES -> raw.toDouble()
                ComplicationTensorSemantics.INDEPENDENT_LOGITS -> {
                    val value = raw.toDouble()
                    if (value >= 0.0) {
                        1.0 / (1.0 + kotlin.math.exp(-value))
                    } else {
                        val exp = kotlin.math.exp(value)
                        exp / (1.0 + exp)
                    }
                }
            }
            if (!probability.isFinite() || probability !in 0.0..1.0) {
                return invalid(
                    inference,
                    "Declared probability output contains a value outside 0..1."
                )
            }
            ComplicationClassProbability(outputChannelOrder[index], probability)
        }

        val assessed = ComplicationModelOutputContract.assess(
            modelId = inference.modelId.orEmpty(),
            modelVersion = inference.modelVersion.orEmpty(),
            probabilities = probabilities,
            thresholds = thresholds
        )
        if (assessed.status == ComplicationModelOutputStatus.INVALID_OUTPUT) {
            return ComplicationInferenceAssessment(
                ComplicationInferenceStatus.INVALID_MODEL_OUTPUT,
                inference,
                assessed,
                assessed.issues
            )
        }
        return ComplicationInferenceAssessment(
            status = when (assessed.status) {
                ComplicationModelOutputStatus.REVIEW_FLAGS_AVAILABLE ->
                    ComplicationInferenceStatus.REVIEW_FLAGS_AVAILABLE
                ComplicationModelOutputStatus.NO_REVIEW_FLAGS_ABOVE_THRESHOLD ->
                    ComplicationInferenceStatus.NO_REVIEW_FLAGS_ABOVE_THRESHOLD
                ComplicationModelOutputStatus.INVALID_OUTPUT ->
                    ComplicationInferenceStatus.INVALID_MODEL_OUTPUT
            },
            inference = inference,
            assessment = assessed,
            issues = emptyList()
        )
    }

    private fun invalid(
        inference: LocalInferenceResult,
        reason: String
    ) = ComplicationInferenceAssessment(
        status = ComplicationInferenceStatus.INVALID_MODEL_OUTPUT,
        inference = inference,
        assessment = null,
        issues = listOf(reason)
    )
}
