package com.coronaryai.imaging

/**
 * Research-only comparison contract for reviewed pre- and post-PCI observations.
 * A possible new finding is routed to specialist review only; causation and
 * clinical diagnosis are never inferred by this comparator.
 */
enum class ProcedureImagePhase { PRE_PROCEDURE, POST_PROCEDURE }

data class ProcedurePhaseObservation(
    val phase: ProcedureImagePhase,
    val procedureId: String,
    val sourceId: String,
    val viewIdentifier: String,
    val vesselSegmentId: String,
    val acquisitionTimeEpochMillis: Long,
    val qualityUsable: Boolean,
    val findingPresent: Boolean,
    val positiveVisualEvidence: Boolean,
    val reviewerReference: String,
    /** Required when findingPresent is true; labels the reviewed finding category. */
    val findingType: CoronaryComplicationType? = null
)

enum class PrePostComparisonGate {
    POSSIBLE_NEW_POST_PROCEDURE_FINDING_FOR_SPECIALIST_REVIEW,
    NO_NEW_FINDING_IDENTIFIED_IN_REVIEWED_PAIR,
    INDETERMINATE,
    INVALID_COMPARISON
}

enum class PrePostComparisonIssue {
    MISSING_OBSERVATION,
    INVALID_PROVENANCE,
    DIFFERENT_PROCEDURE,
    DIFFERENT_VIEW,
    DIFFERENT_VESSEL_SEGMENT,
    INVALID_ACQUISITION_ORDER,
    UNUSABLE_IMAGE_QUALITY,
    BASELINE_NOT_REVIEWED,
    POST_IMAGE_NOT_REVIEWED,
    BASELINE_FINDING_PRESENT,
    POST_FINDING_LACKS_VISUAL_EVIDENCE,
    POST_FINDING_TYPE_MISSING
}

data class PrePostComplicationComparison(
    val gate: PrePostComparisonGate,
    val issues: List<PrePostComparisonIssue>,
    val findingType: CoronaryComplicationType? = null,
    val researchOnly: Boolean = true,
    val causationEstablished: Boolean = false,
    val clinicalDiagnosisEstablished: Boolean = false
)

object PrePostPciComplicationComparator {
    fun compare(
        pre: ProcedurePhaseObservation?,
        post: ProcedurePhaseObservation?
    ): PrePostComplicationComparison {
        if (pre == null || post == null) {
            return result(PrePostComparisonGate.INVALID_COMPARISON,
                listOf(PrePostComparisonIssue.MISSING_OBSERVATION))
        }
        val issues = mutableListOf<PrePostComparisonIssue>()
        if (pre.phase != ProcedureImagePhase.PRE_PROCEDURE ||
            post.phase != ProcedureImagePhase.POST_PROCEDURE ||
            pre.procedureId.isBlank() || post.procedureId.isBlank() ||
            pre.sourceId.isBlank() || post.sourceId.isBlank() ||
            pre.viewIdentifier.isBlank() || post.viewIdentifier.isBlank() ||
            pre.vesselSegmentId.isBlank() || post.vesselSegmentId.isBlank() ||
            pre.acquisitionTimeEpochMillis <= 0L || post.acquisitionTimeEpochMillis <= 0L
        ) issues += PrePostComparisonIssue.INVALID_PROVENANCE

        if (pre.procedureId != post.procedureId) issues += PrePostComparisonIssue.DIFFERENT_PROCEDURE
        if (!pre.viewIdentifier.trim().equals(post.viewIdentifier.trim(), ignoreCase = true)) {
            issues += PrePostComparisonIssue.DIFFERENT_VIEW
        }
        if (!pre.vesselSegmentId.trim().equals(post.vesselSegmentId.trim(), ignoreCase = true)) {
            issues += PrePostComparisonIssue.DIFFERENT_VESSEL_SEGMENT
        }
        if (post.acquisitionTimeEpochMillis <= pre.acquisitionTimeEpochMillis) {
            issues += PrePostComparisonIssue.INVALID_ACQUISITION_ORDER
        }
        if (!pre.qualityUsable || !post.qualityUsable) {
            issues += PrePostComparisonIssue.UNUSABLE_IMAGE_QUALITY
        }
        if (pre.reviewerReference.isBlank()) issues += PrePostComparisonIssue.BASELINE_NOT_REVIEWED
        if (post.reviewerReference.isBlank()) issues += PrePostComparisonIssue.POST_IMAGE_NOT_REVIEWED
        if (issues.isNotEmpty()) return result(PrePostComparisonGate.INDETERMINATE, issues)

        if (pre.findingPresent) {
            return result(PrePostComparisonGate.INDETERMINATE,
                listOf(PrePostComparisonIssue.BASELINE_FINDING_PRESENT))
        }
        if (post.findingPresent && !post.positiveVisualEvidence) {
            return result(PrePostComparisonGate.INDETERMINATE,
                listOf(PrePostComparisonIssue.POST_FINDING_LACKS_VISUAL_EVIDENCE))
        }
        if (post.findingPresent && post.findingType == null) {
            return result(PrePostComparisonGate.INDETERMINATE,
                listOf(PrePostComparisonIssue.POST_FINDING_TYPE_MISSING))
        }
        return PrePostComplicationComparison(
            gate = if (post.findingPresent)
                PrePostComparisonGate.POSSIBLE_NEW_POST_PROCEDURE_FINDING_FOR_SPECIALIST_REVIEW
            else PrePostComparisonGate.NO_NEW_FINDING_IDENTIFIED_IN_REVIEWED_PAIR,
            issues = emptyList(),
            findingType = post.findingType
        )
    }

    private fun result(
        gate: PrePostComparisonGate,
        issues: List<PrePostComparisonIssue>
    ) = PrePostComplicationComparison(gate = gate, issues = issues)
}
