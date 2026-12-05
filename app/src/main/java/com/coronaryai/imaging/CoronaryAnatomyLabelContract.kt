package com.coronaryai.imaging

/**
 * Explicit model-channel naming contract for future coronary vessel segmentation models.
 *
 * This maps declared output channels to names only. It does not infer anatomy from pixels,
 * establish model accuracy, identify lesions, or enable clinical interpretation.
 */
enum class CoronaryVesselLabel {
    BACKGROUND,
    LAD,
    LCX,
    RCA,
    OTHER,
    UNCERTAIN
}

sealed class CoronaryAnatomyLabelContractResult {
    data class Accepted(val channelByLabel: Map<CoronaryVesselLabel, Int>) :
        CoronaryAnatomyLabelContractResult()

    data class Rejected(val reason: String) : CoronaryAnatomyLabelContractResult()
}

object CoronaryAnatomyLabelContract {
    private val allowedLabels = mapOf(
        "BACKGROUND" to CoronaryVesselLabel.BACKGROUND,
        "LAD" to CoronaryVesselLabel.LAD,
        "LCX" to CoronaryVesselLabel.LCX,
        "RCA" to CoronaryVesselLabel.RCA,
        "OTHER" to CoronaryVesselLabel.OTHER,
        "UNCERTAIN" to CoronaryVesselLabel.UNCERTAIN
    )

    /**
     * Validates an explicitly declared channel list against [outputShape].
     * All three major vessel labels and background are mandatory; extra channels
     * must be explicitly named OTHER or UNCERTAIN.
     */
    fun validate(
        outputLabels: List<String>,
        outputShape: List<Int>
    ): CoronaryAnatomyLabelContractResult {
        if (outputShape.size != 4 || outputShape[0] != 1 ||
            outputShape.any { it <= 0 } || outputShape[3] != outputLabels.size
        ) {
            return CoronaryAnatomyLabelContractResult.Rejected(
                "Expected [1,height,width,channels] output matching the declared label count."
            )
        }
        if (outputLabels.isEmpty() || outputLabels.any { it.isBlank() }) {
            return CoronaryAnatomyLabelContractResult.Rejected(
                "Every output channel must have a non-empty declared label."
            )
        }
        val normalized = outputLabels.map { it.trim().uppercase() }
        if (normalized.distinct().size != normalized.size) {
            return CoronaryAnatomyLabelContractResult.Rejected(
                "Output channel labels must be unique after normalization."
            )
        }
        if (normalized.firstOrNull() != "BACKGROUND") {
            return CoronaryAnatomyLabelContractResult.Rejected(
                "Channel zero must be BACKGROUND."
            )
        }
        val unknown = normalized.filterNot { it in allowedLabels }
        if (unknown.isNotEmpty()) {
            return CoronaryAnatomyLabelContractResult.Rejected(
                "Unrecognized anatomy channel labels: " + unknown.joinToString(", ")
            )
        }
        val mapping = normalized.mapIndexed { index, label -> allowedLabels.getValue(label) to index }.toMap()
        val required = setOf(
            CoronaryVesselLabel.BACKGROUND,
            CoronaryVesselLabel.LAD,
            CoronaryVesselLabel.LCX,
            CoronaryVesselLabel.RCA
        )
        val missing = required - mapping.keys
        if (missing.isNotEmpty()) {
            return CoronaryAnatomyLabelContractResult.Rejected(
                "Required declared channels are missing: " + missing.joinToString(", ")
            )
        }
        return CoronaryAnatomyLabelContractResult.Accepted(mapping)
    }
}
