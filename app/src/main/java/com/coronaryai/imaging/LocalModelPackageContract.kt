package com.coronaryai.imaging

import java.io.File

/**
 * Validates metadata for a future, locally installed coronary segmentation model.
 *
 * This is a contract, not a package importer or trust/signature system. SHA-256 checks
 * that artifact bytes match the supplied manifest value; it does not prove who produced
 * the manifest. Clinical use remains disabled regardless of a successful validation.
 */
data class LocalModelPackageContract(
    val schemaVersion: Int,
    val taskId: String,
    val modelId: String,
    val version: String,
    val artifactFileName: String,
    val sha256: String,
    val inputWidth: Int,
    val inputHeight: Int,
    val inputColorSpace: String,
    val inputNormalization: String,
    val outputShape: List<Int>,
    val outputLabels: List<String>,
    val outputSemantics: String,
    /** Explicit per-channel semantic roles; empty means semantic decoding is disabled. */
    val outputClassRoles: List<String> = emptyList()
) {
    /**
     * Builds semantic bindings only from explicit manifest roles. Channel names such as
     * LAD/LCX/RCA are never guessed to mean lumen or lesion.
     */
    fun toCoronarySegmentationSpec(): CoronarySegmentationSpecResult {
        if (outputClassRoles.size != outputLabels.size) {
            return CoronarySegmentationSpecResult.Rejected(
                "Manifest must explicitly declare one semantic role for every output channel"
            )
        }
        val allowed = mapOf(
            "background" to CoronarySegmentationRole.BACKGROUND,
            "vessel_lumen" to CoronarySegmentationRole.VESSEL_LUMEN,
            "lesion_region" to CoronarySegmentationRole.LESION_REGION,
            "other" to CoronarySegmentationRole.OTHER
        )
        val bindings = outputClassRoles.mapIndexed { index, role ->
            val semanticRole = allowed[role]
                ?: return CoronarySegmentationSpecResult.Rejected(
                    "Unsupported semantic role at output channel $index"
                )
            CoronarySegmentationClassBinding(index, semanticRole, outputLabels[index])
        }
        return CoronarySegmentationSpec.create(
            modelId = modelId,
            modelVersion = version,
            classCount = outputLabels.size,
            bindings = bindings
        )
    }

    /**
     * Validates package metadata and resolves the artifact strictly inside [packageDirectory].
     * This does not check the artifact bytes or load/execute the model.
     */
    fun toDescriptor(packageDirectory: File): LocalModelDescriptor {
        require(schemaVersion == CURRENT_SCHEMA_VERSION) {
            "Unsupported local model package schema."
        }
        require(taskId == CORONARY_SEGMENTATION_TASK) {
            "Unsupported model task."
        }
        require(modelId.matches(MODEL_ID_PATTERN) && version.matches(VERSION_PATTERN)) {
            "Model identity or version is invalid."
        }
        require(artifactFileName.matches(ARTIFACT_NAME_PATTERN)) {
            "Artifact must be a plain .tflite filename."
        }
        require(sha256.matches(SHA256_PATTERN)) { "Artifact SHA-256 is invalid." }
        require(inputWidth in MIN_INPUT_DIMENSION..MAX_INPUT_DIMENSION &&
            inputHeight in MIN_INPUT_DIMENSION..MAX_INPUT_DIMENSION) {
            "Model input dimensions are outside the supported bounds."
        }
        require(inputColorSpace == RGB_COLOR_SPACE &&
            inputNormalization == RGB_ZERO_TO_ONE_NORMALIZATION) {
            "Unsupported input color or normalization contract."
        }
        require(outputShape.size == 4 && outputShape[0] == 1 &&
            outputShape[1] in 1..MAX_OUTPUT_DIMENSION &&
            outputShape[2] in 1..MAX_OUTPUT_DIMENSION &&
            outputShape[3] == outputLabels.size) {
            "Output must be a bounded NHWC segmentation tensor matching its labels."
        }
        require(outputLabels.size in MIN_OUTPUT_LABELS..MAX_OUTPUT_LABELS &&
            outputLabels.all { it.isNotBlank() } &&
            outputLabels.distinct().size == outputLabels.size &&
            outputLabels.first().equals(BACKGROUND_LABEL, ignoreCase = true)) {
            "Output labels must be unique and begin with background."
        }
        require(outputSemantics.isNotBlank()) { "Output semantics must be documented." }

        val root = packageDirectory.canonicalFile
        require(root.isDirectory) { "Local model package directory is unavailable." }
        val artifact = File(root, artifactFileName).canonicalFile
        require(artifact.parentFile == root) {
            "Model artifact must remain directly inside its package directory."
        }

        return LocalModelDescriptor(
            modelId = modelId,
            version = version,
            filePath = artifact.absolutePath,
            sha256 = sha256.lowercase(),
            inputWidth = inputWidth,
            inputHeight = inputHeight,
            outputShape = outputShape.toList(),
            outputSemantics = outputSemantics
        )
    }

    /**
     * Validates the manifest contract and then verifies that the local artifact exists,
     * is within [maxBytes], and matches the declared SHA-256. It never loads or runs a model.
     * A matching digest verifies byte integrity only; it does not authenticate the publisher.
     */
    fun verifyArtifact(
        packageDirectory: File,
        maxBytes: Long = LocalModelArtifactVerifier.DEFAULT_MAX_MODEL_BYTES
    ): ModelVerificationResult {
        val descriptor = try {
            toDescriptor(packageDirectory)
        } catch (failure: Exception) {
            return ModelVerificationResult.Rejected(
                "Invalid model package: " + (failure.message ?: "contract validation failed")
            )
        }
        return LocalModelArtifactVerifier.verify(descriptor, maxBytes)
    }

    companion object {
        const val CURRENT_SCHEMA_VERSION = 1
        const val CORONARY_SEGMENTATION_TASK = "coronary_frame_segmentation"
        const val RGB_COLOR_SPACE = "RGB"
        const val RGB_ZERO_TO_ONE_NORMALIZATION = "RGB_FLOAT32_0_1"
        const val BACKGROUND_LABEL = "background"

        private const val MIN_INPUT_DIMENSION = 16
        private const val MAX_INPUT_DIMENSION = 2048
        private const val MAX_OUTPUT_DIMENSION = 2048
        private const val MIN_OUTPUT_LABELS = 2
        private const val MAX_OUTPUT_LABELS = 16

        private val SHA256_PATTERN = Regex("^[a-fA-F0-9]{64}$")
        private val MODEL_ID_PATTERN = Regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$")
        private val VERSION_PATTERN = Regex("^[A-Za-z0-9][A-Za-z0-9.+_-]{0,31}$")
        private val ARTIFACT_NAME_PATTERN = Regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,119}\\.tflite$")
    }
}
