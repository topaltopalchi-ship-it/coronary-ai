package com.coronaryai.imaging

/**
 * Research-only output contract for potential coronary complications.
 *
 * This is not an image detector and does not diagnose a complication. It validates
 * whether a model candidate carries the minimum provenance and temporal evidence
 * needed to be sent for specialist review.
 */
enum class CoronaryComplicationType {
    DISSECTION,
    PERFORATION,
    MYOCARDIAL_BRIDGE
}

enum class ComplicationInputMode {
    STILL_IMAGE,
    CINE_SEQUENCE
}

enum class ComplicationReviewGate {
    ELIGIBLE_FOR_SPECIALIST_REVIEW,
    INSUFFICIENT_TEMPORAL_EVIDENCE,
    INVALID_CANDIDATE
}

data class ComplicationFrameEvidence(
    val sourceId: String,
    val frameIndex: Int,
    val timestampMillis: Long?,
    val viewIdentifier: String,
    val cardiacPhase: CardiacPhase? = null
)

enum class CardiacPhase {
    SYSTOLE,
    DIASTOLE,
    UNKNOWN
}

data class CoronaryComplicationCandidate(
    val type: CoronaryComplicationType,
    val inputMode: ComplicationInputMode,
    val frames: List<ComplicationFrameEvidence>,
    val vesselSegmentId: String?,
    val confidence: Double,
    /** Model must explicitly report a visible finding, not merely a risk score. */
    val positiveVisualEvidence: Boolean,
    /** For perforation: visible extravascular contrast evidence in the sequence. */
    val extravascularContrastEvidence: Boolean = false,
    /** For myocardial bridge: observed systolic compression. */
    val systolicCompressionEvidence: Boolean = false,
    /** For myocardial bridge: observed diastolic release/re-expansion. */
    val diastolicReleaseEvidence: Boolean = false
)

data class CoronaryComplicationValidation(
    val gate: ComplicationReviewGate,
    val issues: List<String>,
    val researchOnly: Boolean = true,
    val clinicalDiagnosisEstablished: Boolean = false
)

object CoronaryComplicationCandidateValidator {

    fun validate(candidate: CoronaryComplicationCandidate): CoronaryComplicationValidation {
        val issues = mutableListOf<String>()

        if (!candidate.confidence.isFinite() || candidate.confidence !in 0.0..1.0) {
            issues += "Confidence must be finite and within 0..1."
        }
        if (candidate.frames.isEmpty()) {
            issues += "At least one source frame is required."
        }
        if (candidate.frames.any {
                it.sourceId.isBlank() || it.frameIndex < 0 ||
                    (it.timestampMillis != null && it.timestampMillis < 0L) ||
                    it.viewIdentifier.isBlank()
            }
        ) {
            issues += "Every frame requires valid source, frame index, and view provenance."
        }
        val identities = candidate.frames.map {
            Triple(it.sourceId, it.frameIndex, it.timestampMillis)
        }
        if (identities.distinct().size != identities.size) {
            issues += "Frame provenance must be unique."
        }
        if (candidate.vesselSegmentId.isNullOrBlank()) {
            issues += "Vessel segment localization is missing; candidate cannot be localized."
        }
        if (!candidate.positiveVisualEvidence) {
            issues += "A positive visual finding is required; risk scores alone are insufficient."
        }
        if (issues.isNotEmpty()) {
            return CoronaryComplicationValidation(
                gate = ComplicationReviewGate.INVALID_CANDIDATE,
                issues = issues
            )
        }

        val distinctFrames = candidate.frames.distinctBy {
            it.sourceId to it.frameIndex
        }
        val validCineTimeline = hasValidCineTimeline(distinctFrames)

        when (candidate.type) {
            CoronaryComplicationType.DISSECTION -> {
                // A still image may produce a review candidate, never a confirmed diagnosis.
                if (candidate.inputMode == ComplicationInputMode.CINE_SEQUENCE &&
                    !validCineTimeline
                ) {
                    issues += "Cine dissection review requires one source/view, at least two frames, and strictly increasing frame timestamps."
                    return insufficient(issues)
                }
            }

            CoronaryComplicationType.PERFORATION -> {
                if (candidate.inputMode != ComplicationInputMode.CINE_SEQUENCE ||
                    !validCineTimeline || !candidate.extravascularContrastEvidence
                ) {
                    issues += "Perforation review requires a valid single-view Cine timeline and visible extravascular contrast evidence."
                    return insufficient(issues)
                }
            }

            CoronaryComplicationType.MYOCARDIAL_BRIDGE -> {
                val phases = distinctFrames.mapNotNull { it.cardiacPhase }.toSet()
                if (candidate.inputMode != ComplicationInputMode.CINE_SEQUENCE ||
                    !validCineTimeline ||
                    !candidate.systolicCompressionEvidence ||
                    !candidate.diastolicReleaseEvidence ||
                    CardiacPhase.SYSTOLE !in phases ||
                    CardiacPhase.DIASTOLE !in phases
                ) {
                    issues += "Myocardial bridge review requires a valid Cine timeline plus phase-labelled systolic compression and diastolic release evidence."
                    return insufficient(issues)
                }
            }
        }

        return CoronaryComplicationValidation(
            gate = ComplicationReviewGate.ELIGIBLE_FOR_SPECIALIST_REVIEW,
            issues = issues
        )
    }

    /**
     * Temporal evidence must describe one acquisition and one projection.
     * Frame timestamps are checked in frame-index order, not caller list order.
     */
    private fun hasValidCineTimeline(frames: List<ComplicationFrameEvidence>): Boolean {
        if (frames.size < 2) return false
        if (frames.map { it.sourceId }.distinct().size != 1) return false
        if (frames.map { it.viewIdentifier }.distinct().size != 1) return false
        if (frames.map { it.frameIndex }.distinct().size != frames.size) return false

        val ordered = frames.sortedBy { it.frameIndex }
        val timestamps = ordered.map { it.timestampMillis ?: return false }
        if (timestamps.any { it < 0L }) return false
        return timestamps.zipWithNext().all { (previous, current) -> current > previous }
    }

    private fun insufficient(issues: List<String>) = CoronaryComplicationValidation(
        gate = ComplicationReviewGate.INSUFFICIENT_TEMPORAL_EVIDENCE,
        issues = issues
    )
}
