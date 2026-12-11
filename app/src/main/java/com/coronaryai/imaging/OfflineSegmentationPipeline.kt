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
    val skeletonization: SkeletonizationResult? = null,
    /** Validated output-channel indices; this is a label map, not a vessel diagnosis. */
    val anatomyChannelByLabel: Map<CoronaryVesselLabel, Int> = emptyMap()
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
        minimumForegroundPixels: Int = 8,
        targetVesselLabel: CoronaryVesselLabel? = null
    ): OfflineSegmentationAnalysis {
        require(targetClassIndex == null || targetVesselLabel == null) {
            "Specify either a raw class index or a validated coronary vessel label, not both"
        }
        val inference = runtime.infer(input)
        val segmentation = if (
            inference.status == LocalInferenceStatus.OUTPUT_AVAILABLE &&
            inference.outputShape.size == 4
        ) {
            SpatialSegmentationDecoder.decode(inference)
        } else {
            null
        }
        val anatomyMapping = runtime.loadedDescriptor()?.outputLabels
            ?.takeIf { it.isNotEmpty() }
            ?.let { labels ->
                (CoronaryAnatomyLabelContract.validate(labels, inference.outputShape)
                    as? CoronaryAnatomyLabelContractResult.Accepted)?.channelByLabel
            }
            .orEmpty()
        val resolvedTargetClass = targetVesselLabel?.let { anatomyMapping[it] }
            ?: targetClassIndex
        val skeletonization = if (resolvedTargetClass != null &&
            segmentation is SegmentationDecodeResult.Decoded
        ) {
            BinaryMaskSkeletonizer.extract(
                segmentation.mask, resolvedTargetClass, minimumForegroundPixels
            )
        } else {
            null
        }
        return OfflineSegmentationAnalysis(
            inference = inference,
            segmentation = segmentation,
            skeletonization = skeletonization,
            anatomyChannelByLabel = anatomyMapping
        )
    }

    override fun close() = runtime.close()
}
