package com.coronaryai.imaging

/**
 * Bridges reviewed sequence-frame provenance to the complication review contract.
 *
 * This adapter does not detect complications. Positive visual evidence, finding type,
 * vessel segment, confidence, and cardiac-phase labels must come from a separately
 * validated detector or an identified human reviewer. It only ensures those labels
 * refer to frames that were actually selected and successfully processed in this
 * research sequence.
 */
data class CardiacPhaseFrameLabel(
    val sourceId: String,
    val frameIndex: Int,
    val timestampMillis: Long?,
    val viewIdentifier: String,
    val phase: CardiacPhase
)

sealed class ComplicationCandidateAssemblyResult {
    data class Accepted(
        val candidate: CoronaryComplicationCandidate,
        val validation: CoronaryComplicationValidation
    ) : ComplicationCandidateAssemblyResult()

    data class Rejected(val issues: List<String>) : ComplicationCandidateAssemblyResult()
}

object SequenceComplicationCandidateAssembler {

    /**
     * Creates a candidate only from successfully inferred, quality-usable frames.
     * Labels must match the selected frame identity exactly; a nearby timestamp,
     * different projection, or unselected frame is never silently substituted.
     */
    fun assemble(
        sequence: SequenceAnalysisResult,
        type: CoronaryComplicationType,
        inputMode: ComplicationInputMode,
        vesselSegmentId: String?,
        confidence: Double,
        positiveVisualEvidence: Boolean,
        cardiacPhaseLabels: List<CardiacPhaseFrameLabel> = emptyList(),
        extravascularContrastEvidence: Boolean = false,
        systolicCompressionEvidence: Boolean = false,
        diastolicReleaseEvidence: Boolean = false
    ): ComplicationCandidateAssemblyResult {
        val selected = sequence.analyzedFrames
        if (selected.isEmpty()) {
            return rejected("No frames were selected for local inference.")
        }

        val evidence = mutableListOf<ComplicationFrameEvidence>()
        for (frame in selected) {
            if (!frame.quality.usableForReview) {
                return rejected("A selected frame failed the image-quality review gate.")
            }
            if (frame.analysis.inference.status != LocalInferenceStatus.OUTPUT_AVAILABLE) {
                return rejected("A selected frame has no available inference output.")
            }
            if (frame.analysis.sourceFrameMask == null) {
                return rejected("A selected frame has no segmentation mask in original source-frame coordinates.")
            }
            val provenance = frame.quality.provenance
            if (provenance.frameIndex !in 0L..Int.MAX_VALUE.toLong()) {
                return rejected("A selected frame index cannot be represented safely.")
            }
            evidence += ComplicationFrameEvidence(
                sourceId = provenance.sourceId,
                frameIndex = provenance.frameIndex.toInt(),
                timestampMillis = provenance.timestampMillis,
                viewIdentifier = provenance.viewIdentifier,
                cardiacPhase = null
            )
        }

        return assembleSelectedFrames(
            selectedFrames = evidence,
            type = type,
            inputMode = inputMode,
            vesselSegmentId = vesselSegmentId,
            confidence = confidence,
            positiveVisualEvidence = positiveVisualEvidence,
            cardiacPhaseLabels = cardiacPhaseLabels,
            extravascularContrastEvidence = extravascularContrastEvidence,
            systolicCompressionEvidence = systolicCompressionEvidence,
            diastolicReleaseEvidence = diastolicReleaseEvidence
        )
    }

    /**
     * Lower-level deterministic adapter used by tests and import/review workflows.
     * The caller must pass only frames selected by the sequence inference pipeline.
     */
    fun assembleSelectedFrames(
        selectedFrames: List<ComplicationFrameEvidence>,
        type: CoronaryComplicationType,
        inputMode: ComplicationInputMode,
        vesselSegmentId: String?,
        confidence: Double,
        positiveVisualEvidence: Boolean,
        cardiacPhaseLabels: List<CardiacPhaseFrameLabel> = emptyList(),
        extravascularContrastEvidence: Boolean = false,
        systolicCompressionEvidence: Boolean = false,
        diastolicReleaseEvidence: Boolean = false
    ): ComplicationCandidateAssemblyResult {
        if (selectedFrames.isEmpty()) return rejected("Selected frame evidence is empty.")

        val identities = selectedFrames.map { identity(it) }
        if (identities.distinct().size != identities.size) {
            return rejected("Selected frame evidence contains duplicate identities.")
        }
        if (selectedFrames.any {
                it.sourceId.isBlank() || it.frameIndex < 0 ||
                    it.viewIdentifier.isBlank() ||
                    (it.timestampMillis != null && it.timestampMillis < 0L)
            }
        ) return rejected("Selected frame provenance is invalid.")

        val labelsByIdentity = cardiacPhaseLabels.associateBy {
            listOf(it.sourceId, it.frameIndex.toString(), it.timestampMillis?.toString(), it.viewIdentifier)
        }
        if (labelsByIdentity.size != cardiacPhaseLabels.size) {
            return rejected("Cardiac-phase labels contain duplicate frame identities.")
        }
        val selectedIdentityKeys = selectedFrames.map {
            listOf(it.sourceId, it.frameIndex.toString(), it.timestampMillis?.toString(), it.viewIdentifier)
        }.toSet()
        if (labelsByIdentity.keys.any { it !in selectedIdentityKeys }) {
            return rejected("A cardiac-phase label references a frame outside the selected sequence.")
        }

        val labelledFrames = selectedFrames.map { frame ->
            val key = listOf(
                frame.sourceId, frame.frameIndex.toString(),
                frame.timestampMillis?.toString(), frame.viewIdentifier
            )
            frame.copy(cardiacPhase = labelsByIdentity[key]?.phase)
        }
        val candidate = CoronaryComplicationCandidate(
            type = type,
            inputMode = inputMode,
            frames = labelledFrames,
            vesselSegmentId = vesselSegmentId,
            confidence = confidence,
            positiveVisualEvidence = positiveVisualEvidence,
            extravascularContrastEvidence = extravascularContrastEvidence,
            systolicCompressionEvidence = systolicCompressionEvidence,
            diastolicReleaseEvidence = diastolicReleaseEvidence
        )
        val validation = CoronaryComplicationCandidateValidator.validate(candidate)
        return if (validation.gate == ComplicationReviewGate.ELIGIBLE_FOR_SPECIALIST_REVIEW) {
            ComplicationCandidateAssemblyResult.Accepted(candidate, validation)
        } else {
            ComplicationCandidateAssemblyResult.Rejected(validation.issues)
        }
    }

    private fun identity(frame: ComplicationFrameEvidence) =
        listOf(frame.sourceId, frame.frameIndex.toString(), frame.timestampMillis?.toString(), frame.viewIdentifier)

    private fun rejected(issue: String) = ComplicationCandidateAssemblyResult.Rejected(listOf(issue))
}
