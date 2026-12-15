package com.coronaryai.syntax

/**
 * Coordinates research outputs for one coronary study.
 *
 * SYNTAX and CABG target screening remain independent assessments. This
 * orchestrator never infers CABG-vs-PCI, graft count, conduit choice, or
 * operative instructions from an anatomical score.
 */
sealed class CabgPlanningOutcome {
    object NotRequested : CabgPlanningOutcome()
    data class Blocked(val reasons: List<String>) : CabgPlanningOutcome() {
        init { require(reasons.isNotEmpty()) }
    }
    data class Evaluated(val report: CabgTargetPlanningReport) : CabgPlanningOutcome()
}

data class CoronaryPlanningReport(
    val sourceStudyId: String,
    val syntaxResult: AutomaticSyntaxScoringResult,
    val cabgOutcome: CabgPlanningOutcome
) {
    val syntaxScored: Boolean
        get() = syntaxResult is AutomaticSyntaxScoringResult.Scored

    val cabgEvaluated: Boolean
        get() = cabgOutcome is CabgPlanningOutcome.Evaluated
}

/** One-study orchestration with strict study/model provenance checks. */
object CoronaryPlanningOrchestrator {
    fun evaluate(
        sourceStudyId: String,
        inference: AutomaticSyntaxInference,
        cabgCandidates: List<CabgTargetCandidate> = emptyList(),
        minimumConfidence: Double = AutomaticSyntaxReadinessGate.DEFAULT_MIN_CONFIDENCE
    ): CoronaryPlanningReport {
        require(sourceStudyId.isNotBlank()) { "SOURCE_STUDY_ID_MISSING" }

        val syntaxResult = AutomaticSyntaxScoringAdapter.calculate(inference, minimumConfidence)
        if (cabgCandidates.isEmpty()) {
            return CoronaryPlanningReport(
                sourceStudyId = sourceStudyId,
                syntaxResult = syntaxResult,
                cabgOutcome = CabgPlanningOutcome.NotRequested
            )
        }

        val integrityReasons = mutableListOf<String>()
        if (cabgCandidates.map { it.candidateId }.distinct().size != cabgCandidates.size) {
            integrityReasons += "CABG_TARGET_DUPLICATE_CANDIDATE_IDS"
        }
        if (cabgCandidates.any { it.sourceStudyId != sourceStudyId }) {
            integrityReasons += "CABG_TARGET_SOURCE_STUDY_MISMATCH"
        }
        if (cabgCandidates.any { it.modelId != inference.modelId }) {
            integrityReasons += "CABG_TARGET_MODEL_ID_MISMATCH"
        }
        if (cabgCandidates.any { it.modelRevision != inference.modelRevision }) {
            integrityReasons += "CABG_TARGET_MODEL_REVISION_MISMATCH"
        }

        val cabgOutcome = if (integrityReasons.isNotEmpty()) {
            CabgPlanningOutcome.Blocked(integrityReasons.distinct())
        } else {
            try {
                CabgPlanningOutcome.Evaluated(
                    CabgTargetPlanningEngine.evaluateStudy(cabgCandidates, minimumConfidence)
                )
            } catch (error: IllegalArgumentException) {
                CabgPlanningOutcome.Blocked(
                    listOf("CABG_TARGET_EVALUATION_REJECTED: ${error.message ?: "invalid input"}")
                )
            }
        }

        return CoronaryPlanningReport(
            sourceStudyId = sourceStudyId,
            syntaxResult = syntaxResult,
            cabgOutcome = cabgOutcome
        )
    }
}
