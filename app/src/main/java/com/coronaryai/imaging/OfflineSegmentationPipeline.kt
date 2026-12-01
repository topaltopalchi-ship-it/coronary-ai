package com.coronaryai.imaging

/**
 * Coordinates verified local model inference and generic spatial-mask decoding.
 *
 * This pipeline deliberately stops at a class-index mask. It does not infer vessel
 * names, stenosis percentages, lesion severity, SYNTAX score, or treatment strategy.
 */
data class OfflineSegmentationAnalysis(
    val inference: LocalInferenceResult,
    val segmentation: SegmentationDecodeResult?,
    val skeletonization: SkeletonizationResult? = null
) {
    val researchOnly: Boolean = true
    val clinicalInterpretationAllowed: Boolean = false
}

class OfflineSegmentationPipeline(
    private val runtime: LocalModelRuntime
) : AutoCloseable {
    fun loadModel(descriptor: LocalModelDescriptor): ModelVerificationResult =
        runtime.load(descriptor)

    fun analyze(
        input: ModelTensor,
        targetClassIndex: Int? = null,
        minimumForegroundPixels: Int = 8
    ): OfflineSegmentationAnalysis {
        val inference = runtime.infer(input)
        val segmentation = if (
            inference.status == LocalInferenceStatus.OUTPUT_AVAILABLE &&
            inference.outputShape.size == 4
        ) {
            SpatialSegmentationDecoder.decode(inference)
        } else {
            null
        }
        val skeletonization = if (targetClassIndex != null &&
            segmentation is SegmentationDecodeResult.Decoded
        ) {
            BinaryMaskSkeletonizer.extract(
                segmentation.mask, targetClassIndex, minimumForegroundPixels
            )
        } else {
            null
        }
        return OfflineSegmentationAnalysis(inference, segmentation, skeletonization)
    }

    /**
     * Model-bound coronary research path. Semantic class indices are accepted only
     * when the supplied specification matches the exact model identity/version and
     * the output channel count. No vessel name, stenosis grade, or clinical conclusion
     * is inferred by this adapter.
     */
    fun analyze(
        input: ModelTensor,
        spec: CoronarySegmentationSpec,
        minimumForegroundPixels: Int = 8
    ): OfflineSegmentationAnalysis {
        val inference = runtime.infer(input)
        if (inference.status != LocalInferenceStatus.OUTPUT_AVAILABLE) {
            return OfflineSegmentationAnalysis(inference, null)
        }
        if (inference.modelId != spec.modelId || inference.modelVersion != spec.modelVersion) {
            return OfflineSegmentationAnalysis(
                inference,
                SegmentationDecodeResult.Rejected(
                    "Segmentation specification does not match the loaded model identity/version"
                )
            )
        }
        if (inference.outputShape.size != 4 ||
            inference.outputShape[0] != 1 ||
            inference.outputShape[3] != spec.classCount
        ) {
            return OfflineSegmentationAnalysis(
                inference,
                SegmentationDecodeResult.Rejected(
                    "Segmentation specification class count does not match model output"
                )
            )
        }

        val segmentation = SpatialSegmentationDecoder.decode(inference)
        val vesselClassIndex = spec.classIndexFor(CoronarySegmentationRole.VESSEL_LUMEN)
        val skeletonization = if (
            segmentation is SegmentationDecodeResult.Decoded && vesselClassIndex != null
        ) {
            BinaryMaskSkeletonizer.extract(
                segmentation.mask, vesselClassIndex, minimumForegroundPixels
            )
        } else {
            null
        }
        return OfflineSegmentationAnalysis(inference, segmentation, skeletonization)
    }

    override fun close() = runtime.close()
}
