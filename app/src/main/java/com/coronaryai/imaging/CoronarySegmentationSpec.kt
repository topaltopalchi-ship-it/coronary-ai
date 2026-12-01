package com.coronaryai.imaging

/**
 * Explicit, model-versioned mapping from segmentation class indices to research roles.
 *
 * Class indices are never guessed from model output order. A mapping must be supplied
 * by the verified model package and reviewed with its dataset/model card before use.
 * This contract does not establish that a class truly represents coronary anatomy.
 */
enum class CoronarySegmentationRole {
    BACKGROUND,
    VESSEL_LUMEN,
    LESION_REGION,
    OTHER
}

data class CoronarySegmentationClassBinding(
    val classIndex: Int,
    val role: CoronarySegmentationRole,
    val label: String
) {
    init {
        require(classIndex >= 0)
        require(label.isNotBlank())
    }
}

sealed class CoronarySegmentationSpecResult {
    data class Accepted(val spec: CoronarySegmentationSpec) : CoronarySegmentationSpecResult()
    data class Rejected(val reason: String) : CoronarySegmentationSpecResult()
}

/**
 * Research-only semantic contract for one exact model version.
 * The class count must match the model output's final NHWC dimension.
 */
data class CoronarySegmentationSpec private constructor(
    val modelId: String,
    val modelVersion: String,
    val classCount: Int,
    val bindings: List<CoronarySegmentationClassBinding>
) {
    val researchOnly: Boolean = true
    val clinicalInterpretationAllowed: Boolean = false

    fun classIndexFor(role: CoronarySegmentationRole): Int? =
        bindings.singleOrNull { it.role == role }?.classIndex

    /**
     * Checks that runtime output belongs to this exact model contract before any
     * semantic class index is used. Returns a rejection reason, or null when valid.
     */
    fun incompatibilityReason(
        actualModelId: String?,
        actualModelVersion: String?,
        outputShape: List<Int>
    ): String? {
        if (actualModelId != modelId || actualModelVersion != modelVersion) {
            return "Segmentation specification does not match the loaded model identity/version"
        }
        if (outputShape.size != 4 || outputShape[0] != 1) {
            return "Expected a single-batch NHWC segmentation output"
        }
        if (outputShape[1] <= 0 || outputShape[2] <= 0 ||
            outputShape[3] != classCount
        ) {
            return "Segmentation output dimensions or class count do not match the specification"
        }
        return null
    }

    companion object {
        fun create(
            modelId: String,
            modelVersion: String,
            classCount: Int,
            bindings: List<CoronarySegmentationClassBinding>
        ): CoronarySegmentationSpecResult {
            if (modelId.isBlank() || modelVersion.isBlank()) {
                return CoronarySegmentationSpecResult.Rejected("Model identity and version are required")
            }
            if (classCount < 2 || classCount > 256) {
                return CoronarySegmentationSpecResult.Rejected("Class count is outside the supported range")
            }
            if (bindings.isEmpty()) {
                return CoronarySegmentationSpecResult.Rejected("At least one class binding is required")
            }
            if (bindings.any { it.classIndex !in 0 until classCount }) {
                return CoronarySegmentationSpecResult.Rejected("A class index is outside the model output range")
            }
            if (bindings.map { it.classIndex }.distinct().size != bindings.size) {
                return CoronarySegmentationSpecResult.Rejected("Class indices must be unique")
            }
            if (bindings.map { it.role }.distinct().size != bindings.size) {
                return CoronarySegmentationSpecResult.Rejected("Semantic roles must be unique")
            }
            if (bindings.none { it.role == CoronarySegmentationRole.BACKGROUND }) {
                return CoronarySegmentationSpecResult.Rejected("An explicit background class is required")
            }
            if (bindings.none { it.role == CoronarySegmentationRole.VESSEL_LUMEN }) {
                return CoronarySegmentationSpecResult.Rejected("An explicit vessel-lumen class is required")
            }
            return CoronarySegmentationSpecResult.Accepted(
                CoronarySegmentationSpec(
                    modelId = modelId,
                    modelVersion = modelVersion,
                    classCount = classCount,
                    bindings = bindings.toList()
                )
            )
        }
    }
}
