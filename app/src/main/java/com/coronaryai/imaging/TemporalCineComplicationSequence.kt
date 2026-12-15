package com.coronaryai.imaging

/**
 * Metadata contract for one temporal Cine view.
 *
 * A sequence represents one source and one projection/view. Different C-arm views
 * must be represented as separate sequences and associated only by a later,
 * independently validated cross-view stage.
 *
 * This contract validates metadata/evidence provenance only. It does not inspect
 * pixels, detect contrast leakage, diagnose complications, or establish physiology.
 */
enum class TemporalCineComplicationTask {
    DISSECTION,
    PERFORATION,
    MYOCARDIAL_BRIDGE
}

enum class TemporalCardiacPhase {
    SYSTOLE,
    DIASTOLE,
    UNKNOWN
}

enum class CardiacPhaseEvidenceSource {
    ACQUISITION_METADATA,
    SPECIALIST_ANNOTATION,
    NONE
}

enum class TemporalCineSequenceStatus {
    ELIGIBLE_FOR_RESEARCH_INFERENCE,
    INSUFFICIENT_EVIDENCE,
    INVALID_SEQUENCE
}

data class TemporalCineFrameMetadata(
    val sourceId: String,
    val frameIndex: Long,
    val timestampMillis: Long?,
    val viewIdentifier: String,
    val primaryAngleDegrees: Double? = null,
    val secondaryAngleDegrees: Double? = null,
    val cardiacPhase: TemporalCardiacPhase = TemporalCardiacPhase.UNKNOWN,
    val phaseEvidenceSource: CardiacPhaseEvidenceSource = CardiacPhaseEvidenceSource.NONE
)

data class TemporalCineSequenceEvidence(
    val task: TemporalCineComplicationTask,
    val frames: List<TemporalCineFrameMetadata>,
    /** Frame indices explicitly annotated as showing extravascular contrast. */
    val extravascularContrastEvidenceFrameIndices: Set<Long> = emptySet(),
    /** Expert-reviewed systolic compression evidence; not inferred from image order. */
    val systolicCompressionEvidence: Boolean = false,
    /** Expert-reviewed diastolic release evidence; not inferred from image order. */
    val diastolicReleaseEvidence: Boolean = false
)

data class TemporalCineSequenceValidation(
    val status: TemporalCineSequenceStatus,
    val issues: List<String>,
    val orderedFrames: List<TemporalCineFrameMetadata>,
    val researchOnly: Boolean = true,
    val clinicalDiagnosisEstablished: Boolean = false
)

object TemporalCineComplicationSequenceValidator {

    fun validate(evidence: TemporalCineSequenceEvidence): TemporalCineSequenceValidation {
        val issues = mutableListOf<String>()
        val frames = evidence.frames

        if (frames.isEmpty()) {
            issues += "At least one Cine frame is required."
            return invalid(issues)
        }
        if (frames.any { it.sourceId.isBlank() || it.viewIdentifier.isBlank() }) {
            issues += "Every frame requires a non-blank source identifier and view identifier."
        }
        if (frames.any { it.frameIndex < 0L }) {
            issues += "Frame indices must be non-negative."
        }
        if (frames.map { it.sourceId }.distinct().size != 1) {
            issues += "A temporal Cine sequence cannot mix source identifiers."
        }
        if (frames.map { it.viewIdentifier }.distinct().size != 1) {
            issues += "Different projection views must be validated as separate temporal sequences."
        }
        if (frames.map { it.frameIndex }.distinct().size != frames.size) {
            issues += "Frame indices must be unique within a sequence."
        }
        if (frames.any {
                (it.primaryAngleDegrees != null && !it.primaryAngleDegrees.isFinite()) ||
                    (it.secondaryAngleDegrees != null && !it.secondaryAngleDegrees.isFinite())
            }
        ) {
            issues += "Projection angles must be finite when provided."
        }
        if (frames.any {
                (it.cardiacPhase == TemporalCardiacPhase.UNKNOWN &&
                    it.phaseEvidenceSource != CardiacPhaseEvidenceSource.NONE) ||
                    (it.cardiacPhase != TemporalCardiacPhase.UNKNOWN &&
                        it.phaseEvidenceSource == CardiacPhaseEvidenceSource.NONE)
            }
        ) {
            issues += "Known cardiac phases require explicit acquisition or specialist evidence; UNKNOWN must not claim a source."
        }

        val ordered = frames.sortedBy { it.frameIndex }
        if (ordered.any { it.timestampMillis == null || it.timestampMillis < 0L }) {
            issues += "Every temporal frame requires a non-negative source-relative timestamp."
        } else {
            val timestamps = ordered.mapNotNull { it.timestampMillis }
            if (timestamps.distinct().size != timestamps.size) {
                issues += "Frame timestamps must be unique."
            }
            if (timestamps.zipWithNext().any { (first, second) -> second <= first }) {
                issues += "Timestamps must increase strictly with frame index."
            }
        }

        val knownFrameIndices = frames.map { it.frameIndex }.toSet()
        if (!knownFrameIndices.containsAll(evidence.extravascularContrastEvidenceFrameIndices)) {
            issues += "Extravascular-contrast evidence references a frame outside this sequence."
        }
        if (issues.isNotEmpty()) return invalid(issues, ordered)

        when (evidence.task) {
            TemporalCineComplicationTask.DISSECTION -> {
                // A temporal sequence can support research review; localization is separate.
                if (ordered.size < 2) {
                    issues += "Cine dissection analysis requires at least two frames."
                    return insufficient(issues, ordered)
                }
            }

            TemporalCineComplicationTask.PERFORATION -> {
                if (ordered.size < 2 ||
                    evidence.extravascularContrastEvidenceFrameIndices.isEmpty()
                ) {
                    issues += "Perforation review requires multi-frame Cine and explicitly annotated extravascular-contrast evidence."
                    return insufficient(issues, ordered)
                }
            }

            TemporalCineComplicationTask.MYOCARDIAL_BRIDGE -> {
                val phases = ordered.map { it.cardiacPhase }.toSet()
                if (ordered.size < 2 ||
                    TemporalCardiacPhase.SYSTOLE !in phases ||
                    TemporalCardiacPhase.DIASTOLE !in phases ||
                    !evidence.systolicCompressionEvidence ||
                    !evidence.diastolicReleaseEvidence
                ) {
                    issues += "Myocardial bridge review requires verified systolic and diastolic frames plus expert-reviewed compression and release evidence."
                    return insufficient(issues, ordered)
                }
            }
        }

        return TemporalCineSequenceValidation(
            status = TemporalCineSequenceStatus.ELIGIBLE_FOR_RESEARCH_INFERENCE,
            issues = emptyList(),
            orderedFrames = ordered
        )
    }

    private fun invalid(
        issues: List<String>,
        ordered: List<TemporalCineFrameMetadata> = emptyList()
    ) = TemporalCineSequenceValidation(
        status = TemporalCineSequenceStatus.INVALID_SEQUENCE,
        issues = issues,
        orderedFrames = ordered
    )

    private fun insufficient(
        issues: List<String>,
        ordered: List<TemporalCineFrameMetadata>
    ) = TemporalCineSequenceValidation(
        status = TemporalCineSequenceStatus.INSUFFICIENT_EVIDENCE,
        issues = issues,
        orderedFrames = ordered
    )
}
