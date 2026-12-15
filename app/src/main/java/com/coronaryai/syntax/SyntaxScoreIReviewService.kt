package com.coronaryai.syntax

/**
 * Explicit specialist sign-off for the findings that feed the research SYNTAX I
 * calculator. This is a workflow gate, not authentication or an electronic signature.
 */
data class SyntaxScoreISpecialistApproval(
    val coronaryDominanceConfirmed: Boolean,
    val bothCoronarySystemsReviewed: Boolean,
    val lesionSegmentsConfirmed: Boolean,
    val stenosisSeverityConfirmed: Boolean,
    val lesionMorphologyAndModifiersConfirmed: Boolean,
    val serialLesionGroupingConfirmed: Boolean,
    val diffuseSmallVesselFindingsConfirmed: Boolean
) {
    val isComplete: Boolean
        get() = coronaryDominanceConfirmed &&
            bothCoronarySystemsReviewed &&
            lesionSegmentsConfirmed &&
            stenosisSeverityConfirmed &&
            lesionMorphologyAndModifiersConfirmed &&
            serialLesionGroupingConfirmed &&
            diffuseSmallVesselFindingsConfirmed
}

data class SyntaxScoreIApprovedReport(
    val calculatorVersion: String,
    val result: SyntaxScoreIResult,
    val specialistApproval: SyntaxScoreISpecialistApproval,
    val researchOnly: Boolean = true,
    val clinicalUsePermitted: Boolean = false
) {
    init {
        require(specialistApproval.isComplete)
        require(researchOnly && !clinicalUsePermitted)
    }
}

/**
 * Gate between clinician-reviewed lesion data and the existing auditable
 * research calculator. No image-derived finding can bypass this approval object.
 */
object SyntaxScoreIReviewService {
    const val CALCULATOR_VERSION = "SYNTAX_I_RESEARCH_RULESET_0.1"

    fun calculateAfterSpecialistApproval(
        input: SyntaxScoreIInput,
        approval: SyntaxScoreISpecialistApproval
    ): SyntaxScoreIApprovedReport {
        require(approval.isComplete) {
            "SYNTAX I calculation is blocked until every required specialist review is confirmed"
        }
        require(input.leftAndRightSystemsReviewed && input.lesionGroupingConfirmed) {
            "The input must record bilateral coronary review and confirmed lesion grouping"
        }
        return SyntaxScoreIApprovedReport(
            calculatorVersion = CALCULATOR_VERSION,
            result = SyntaxScoreICalculator.calculate(input),
            specialistApproval = approval
        )
    }
}
