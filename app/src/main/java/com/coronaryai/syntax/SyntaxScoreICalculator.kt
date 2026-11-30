package com.coronaryai.syntax

/**
 * Transparent research-only SYNTAX Score I calculation.
 *
 * The result is not a clinical recommendation and must not be used without
 * angiographic specialist review and validation against the official calculator.
 */
data class SyntaxLesionScore(
    val lesionId: String,
    val segmentWeights: Map<String, Double>,
    val stenosisMultiplier: Int,
    val weightedSegmentPoints: Double,
    val modifierPoints: Int,
    val totalPoints: Double
)

data class SyntaxScoreIResult(
    val dominance: SyntaxCoronaryDominance,
    val lesionScores: List<SyntaxLesionScore>,
    val totalScore: Double,
    val researchOnly: Boolean = true,
    val requiresSpecialistConfirmation: Boolean = true
)

object SyntaxScoreICalculator {
    fun calculate(input: SyntaxScoreIInput): SyntaxScoreIResult {
        require(input.leftAndRightSystemsReviewed) {
            "Both coronary systems must be reviewed before calculation"
        }
        require(input.lesionGroupingConfirmed) {
            "Lesion grouping must be specialist-confirmed before calculation"
        }

        val lesionScores = input.lesions.map { lesion ->
            // SYNTAX tutorial: for a CTO, enter only the segment where occlusion starts.
            require(lesion.chronicTotalOcclusion == null || lesion.segmentCodes.size == 1) {
                "A CTO must identify only its starting segment; distal segments must not be scored"
            }

            val weights = SyntaxSegmentWeightTable.weights(lesion.segmentCodes, input.dominance)
            val rules = SyntaxLesionRuleCalculator.calculate(lesion)
            val weightedSegments = weights.values.sum() * rules.stenosisMultiplier
            val total = weightedSegments + rules.modifierPoints

            SyntaxLesionScore(
                lesionId = lesion.lesionId,
                segmentWeights = weights,
                stenosisMultiplier = rules.stenosisMultiplier,
                weightedSegmentPoints = weightedSegments,
                modifierPoints = rules.modifierPoints,
                totalPoints = total
            )
        }

        return SyntaxScoreIResult(
            dominance = input.dominance,
            lesionScores = lesionScores,
            totalScore = lesionScores.sumOf { it.totalPoints }
        )
    }
}
