package com.coronaryai.imaging

/**
 * Final fail-closed bridge from offline segmentation to geometric narrowing candidates.
 *
 * The calibration must identify the exact source frame represented by the mask.
 * This class produces research-only geometric candidates; it does not diagnose stenosis,
 * calculate a clinical QCA result, or recommend treatment.
 */
object OfflineCoronaryGeometryGate {
    fun sourceFrameIdentity(provenance: FrameProvenance): String =
        "${provenance.sourceId}#${provenance.frameIndex}"

    fun detectNarrowingCandidates(
        analysis: OfflineSegmentationAnalysis,
        calibration: MetricCalibration,
        expectedLumenClassIndex: Int,
        config: CenterlineNarrowingCandidateDetector.Config =
            CenterlineNarrowingCandidateDetector.Config()
    ): NarrowingCandidateDetectionResult {
        if (!calibration.isUsableForResearchMeasurement) {
            return NarrowingCandidateDetectionResult.Rejected(
                "Approved metric calibration is required"
            )
        }
        val mask = analysis.sourceFrameMask
            ?: return NarrowingCandidateDetectionResult.Rejected(
                "A source-frame-projected segmentation mask is required"
            )
        if (expectedLumenClassIndex !in 0 until mask.classCount) {
            return NarrowingCandidateDetectionResult.Rejected(
                "Expected lumen class is outside the segmentation class range"
            )
        }
        if (mask.width != calibration.imageWidth ||
            mask.height != calibration.imageHeight
        ) {
            return NarrowingCandidateDetectionResult.Rejected(
                "Source-frame mask and calibration dimensions do not match"
            )
        }
        val frameIdentity = sourceFrameIdentity(mask.provenance)
        if (calibration.sourceFrameId != frameIdentity) {
            return NarrowingCandidateDetectionResult.Rejected(
                "Calibration belongs to a different source frame"
            )
        }
        val graph = (analysis.skeletonization as? SkeletonizationResult.Extracted)?.graph
            ?: return NarrowingCandidateDetectionResult.Rejected(
                "A successfully extracted source-frame skeleton is required"
            )
        if (graph.width != mask.width || graph.height != mask.height ||
            graph.classIndex != expectedLumenClassIndex
        ) {
            return NarrowingCandidateDetectionResult.Rejected(
                "Skeleton dimensions or semantic class do not match the source-frame lumen mask"
            )
        }
        return CenterlineNarrowingCandidateDetector.detectFromMask(
            mask = mask,
            skeleton = graph,
            calibration = calibration,
            config = config
        )
    }
}
