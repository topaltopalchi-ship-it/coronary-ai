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
    /** Segmentation mask mapped back to original source-frame pixel coordinates. */
    val sourceFrameMask: SpatialSegmentationMask? = null,
    /** Segmentation mask mapped to the original imported image pixel grid when safe. */
    val originalImageMask: SpatialSegmentationMask? = null,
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
        val decodedMask = (segmentation as? SegmentationDecodeResult.Decoded)?.mask
        val sourceFrameMask = decodedMask?.projectToSourceFrame()
        val originalImageMask = decodedMask?.projectToOriginalImage()
        val skeletonization = if (targetClassIndex != null && sourceFrameMask != null) {
            BinaryMaskSkeletonizer.extract(
                sourceFrameMask, targetClassIndex, minimumForegroundPixels
            )
        } else {
            null
        }
        return OfflineSegmentationAnalysis(
            inference = inference,
            segmentation = segmentation,
            sourceFrameMask = sourceFrameMask,
            originalImageMask = originalImageMask,
            skeletonization = skeletonization
        )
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
        val incompatibility = spec.incompatibilityReason(
            inference.modelId, inference.modelVersion, inference.outputShape
        )
        if (incompatibility != null) {
            return OfflineSegmentationAnalysis(
                inference, SegmentationDecodeResult.Rejected(incompatibility)
            )
        }

        val segmentation = SpatialSegmentationDecoder.decode(inference)
        val vesselClassIndex = spec.classIndexFor(CoronarySegmentationRole.VESSEL_LUMEN)
        val decodedMask = (segmentation as? SegmentationDecodeResult.Decoded)?.mask
        val sourceFrameMask = decodedMask?.projectToSourceFrame()
        val originalImageMask = decodedMask?.projectToOriginalImage()
        val skeletonization = if (sourceFrameMask != null && vesselClassIndex != null) {
            BinaryMaskSkeletonizer.extract(
                sourceFrameMask, vesselClassIndex, minimumForegroundPixels
            )
        } else {
            null
        }
        return OfflineSegmentationAnalysis(
            inference = inference,
            segmentation = segmentation,
            sourceFrameMask = sourceFrameMask,
            originalImageMask = originalImageMask,
            skeletonization = skeletonization
        )
    }

    override fun close() = runtime.close()
}
