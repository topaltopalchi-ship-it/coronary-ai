package com.coronaryai.imaging

/**
 * Research-only proposal generator for local lumen-width reductions along one ordered vessel path.
 *
 * It compares each sampled cross-section with robust median widths from nearby flanking
 * windows. Results are geometric candidates only: this is not stenosis diagnosis, QCA,
 * lesion classification, or a treatment recommendation.
 */
data class CenterlineNarrowingCandidate(
    val startCenterlineIndex: Int,
    val endCenterlineIndex: Int,
    val minimumLumenWidthMillimeters: Double,
    val localReferenceWidthMillimeters: Double,
    val minimumWidthRatio: Double,
    val calibrationId: String,
    val sourceFrameId: String,
    val researchOnly: Boolean = true
) {
    init {
        require(startCenterlineIndex >= 0 && endCenterlineIndex >= startCenterlineIndex)
        require(minimumLumenWidthMillimeters.isFinite() && minimumLumenWidthMillimeters > 0.0)
        require(localReferenceWidthMillimeters.isFinite() && localReferenceWidthMillimeters > 0.0)
        require(minimumWidthRatio.isFinite() && minimumWidthRatio in 0.0..1.0)
        require(calibrationId.isNotBlank() && sourceFrameId.isNotBlank())
        require(researchOnly)
    }
}

sealed class NarrowingCandidateDetectionResult {
    data class Candidates(
        val items: List<CenterlineNarrowingCandidate>,
        val sampledWidthsMillimeters: List<Double>,
        val researchOnly: Boolean = true
    ) : NarrowingCandidateDetectionResult() {
        init {
            require(sampledWidthsMillimeters.isNotEmpty())
            require(sampledWidthsMillimeters.all { it.isFinite() && it > 0.0 })
            require(researchOnly)
        }
    }

    data class Rejected(val reason: String) : NarrowingCandidateDetectionResult()
}

object CenterlineNarrowingCandidateDetector {
    data class Config(
        /** Number of cross-sections sampled on each side for the local reference. */
        val referenceWindowPoints: Int = 3,
        /** Excluded points between the candidate and each reference window. */
        val referenceGapPoints: Int = 2,
        /** Research heuristic only; not a clinical stenosis threshold. */
        val maximumCandidateToReferenceRatio: Double = 0.75,
        val minimumConsecutiveCandidatePoints: Int = 2
    ) {
        init {
            require(referenceWindowPoints >= 2)
            require(referenceGapPoints >= 0)
            require(maximumCandidateToReferenceRatio.isFinite() &&
                maximumCandidateToReferenceRatio in 0.05..0.95)
            require(minimumConsecutiveCandidatePoints >= 1)
        }
    }

    /**
     * End-to-end research path from a semantic lumen mask to candidate intervals.
     * The supplied skeleton must belong to the same mask and calibration coordinate space.
     */
    fun detectFromMask(
        mask: SpatialSegmentationMask,
        skeleton: BinarySkeletonGraph,
        calibration: MetricCalibration,
        config: Config = Config()
    ): NarrowingCandidateDetectionResult {
        val sampling = MaskCrossSectionSampler.sample(mask, skeleton, calibration)
        if (sampling !is MaskCrossSectionSamplingResult.Sampled) {
            return NarrowingCandidateDetectionResult.Rejected(
                (sampling as MaskCrossSectionSamplingResult.Rejected).reason
            )
        }
        return detect(sampling.samples, calibration, config)
    }

    fun detect(
        samples: List<MaskCrossSectionSample>,
        calibration: MetricCalibration,
        config: Config = Config()
    ): NarrowingCandidateDetectionResult {
        if (!calibration.isUsableForResearchMeasurement) {
            return NarrowingCandidateDetectionResult.Rejected(
                "Approved metric calibration is required for millimetre-based candidate analysis"
            )
        }
        if (samples.size < (config.referenceWindowPoints * 2 +
                config.referenceGapPoints * 2 + config.minimumConsecutiveCandidatePoints)
        ) {
            return NarrowingCandidateDetectionResult.Rejected(
                "Insufficient cross-sections for flanking reference windows"
            )
        }

        val ordered = samples.sortedBy { it.centerlineIndex }
        if (ordered.any { it.centerlineIndex < 0 } ||
            ordered.map { it.centerlineIndex }.distinct().size != ordered.size ||
            ordered.zipWithNext().any { (a, b) -> b.centerlineIndex != a.centerlineIndex + 1 }
        ) {
            return NarrowingCandidateDetectionResult.Rejected(
                "Cross-section indices must be unique and form one contiguous ordered path"
            )
        }
        if (ordered.any { it.edgePair.centerlineIndex != it.centerlineIndex }) {
            return NarrowingCandidateDetectionResult.Rejected(
                "Edge-pair indices must match their sampled centerline indices"
            )
        }

        val widths = ordered.map { sample ->
            calibration.measureDistance(
                sample.edgePair.firstXPixel,
                sample.edgePair.firstYPixel,
                sample.edgePair.secondXPixel,
                sample.edgePair.secondYPixel
            )?.valueMillimeters ?: return NarrowingCandidateDetectionResult.Rejected(
                "A cross-section could not be measured with the approved calibration"
            )
        }
        if (widths.any { !it.isFinite() || it <= 0.0 }) {
            return NarrowingCandidateDetectionResult.Rejected(
                "Cross-section widths must be finite and positive"
            )
        }

        val firstUsable = config.referenceWindowPoints + config.referenceGapPoints
        val lastUsable = widths.lastIndex - config.referenceWindowPoints - config.referenceGapPoints
        if (firstUsable > lastUsable) {
            return NarrowingCandidateDetectionResult.Rejected(
                "No centerline point has complete flanking reference windows"
            )
        }

        val referenceByIndex = HashMap<Int, Double>()
        val isCandidate = BooleanArray(widths.size)
        for (index in firstUsable..lastUsable) {
            val leftEnd = index - config.referenceGapPoints - 1
            val leftStart = leftEnd - config.referenceWindowPoints + 1
            val rightStart = index + config.referenceGapPoints + 1
            val rightEnd = rightStart + config.referenceWindowPoints - 1
            val referenceValues = (leftStart..leftEnd).map { widths[it] } +
                (rightStart..rightEnd).map { widths[it] }
            val reference = median(referenceValues)
            if (!reference.isFinite() || reference <= 0.0) {
                return NarrowingCandidateDetectionResult.Rejected(
                    "Local reference width is invalid"
                )
            }
            referenceByIndex[index] = reference
            isCandidate[index] =
                widths[index] / reference <= config.maximumCandidateToReferenceRatio
        }

        val candidates = ArrayList<CenterlineNarrowingCandidate>()
        var index = firstUsable
        while (index <= lastUsable) {
            if (!isCandidate[index]) {
                index++
                continue
            }
            val start = index
            while (index + 1 <= lastUsable && isCandidate[index + 1]) index++
            val end = index
            if (end - start + 1 >= config.minimumConsecutiveCandidatePoints) {
                val localReference = (start..end).map { referenceByIndex.getValue(it) }.average()
                val minimumWidth = (start..end).minOf { widths[it] }
                candidates += CenterlineNarrowingCandidate(
                    startCenterlineIndex = ordered[start].centerlineIndex,
                    endCenterlineIndex = ordered[end].centerlineIndex,
                    minimumLumenWidthMillimeters = minimumWidth,
                    localReferenceWidthMillimeters = localReference,
                    minimumWidthRatio = minimumWidth / localReference,
                    calibrationId = calibration.calibrationId,
                    sourceFrameId = calibration.sourceFrameId
                )
            }
            index++
        }

        return NarrowingCandidateDetectionResult.Candidates(
            items = candidates,
            sampledWidthsMillimeters = widths
        )
    }

    private fun median(values: List<Double>): Double {
        val sorted = values.sorted()
        val middle = sorted.size / 2
        return if (sorted.size % 2 == 0) {
            (sorted[middle - 1] + sorted[middle]) / 2.0
        } else {
            sorted[middle]
        }
    }
}
