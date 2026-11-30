package com.coronaryai.syntax

data class SyntaxLesionScore(
    val lesionId: String,
    val segmentWeights: Map<String, Double>,
    val stenosisMultiplier: Int,
    val weightedSegmentPoints: Double,
    val modifierPoints: Int,
    /** Auditable per-rule contributions; these are research-rule outputs, not clinical findings. */
    val modifierDetails: Map<String, Int> = emptyMap(),
    val totalPoints: Double
)

data class SyntaxScoreIResult(
    val dominance: SyntaxCoronaryDominance,
    val lesionScores: List<SyntaxLesionScore>,
    val diffuseSmallVesselPoints: Int,
    val totalScore: Double,
    val researchOnly: Boolean = true,
    val requiresSpecialistConfirmation: Boolean = true
)

/** Research-only calculator; all inputs and outputs require specialist confirmation. */
object SyntaxScoreICalculator {
    fun calculate(input: SyntaxScoreIInput): SyntaxScoreIResult {
        require(input.leftAndRightSystemsReviewed)
        require(input.lesionGroupingConfirmed)
        require(
            input.lesionSeparationReviews.isEmpty() ||
                SyntaxLesionGroupingReviewer.allReviewedAndConfirmed(input.lesionSeparationReviews)
        ) {
            "Every recorded candidate serial-lesion pair requires a specialist decision before scoring"
        }

        val lesionScores = input.lesions.map { lesion ->
            require(lesion.chronicTotalOcclusion == null || lesion.segmentCodes.size == 1) {
                "For CTO, score only the starting segment; do not score distal segments"
            }
            val weights = SyntaxSegmentWeightTable.weights(lesion.segmentCodes, input.dominance)
            val rules = SyntaxLesionRuleCalculator.calculate(lesion)
            val weighted = weights.values.sum() * rules.stenosisMultiplier
            SyntaxLesionScore(
                lesionId = lesion.lesionId,
                segmentWeights = weights,
                stenosisMultiplier = rules.stenosisMultiplier,
                weightedSegmentPoints = weighted,
                modifierPoints = rules.modifierPoints,
                modifierDetails = rules.modifierDetails,
                totalPoints = weighted + rules.modifierPoints
            )
        }

        input.diffuseSmallVesselSegments.forEach { observation ->
            val linkedLesion = input.lesions.single { it.lesionId == observation.associatedLesionId }
            require(linkedLesion.chronicTotalOcclusion == null) {
                "Diffuse disease cannot be scored for a vessel with total occlusion"
            }
            require(SyntaxSegmentWeightTable.weight(observation.segmentCode, input.dominance) != null) {
                "Diffuse/small-vessel segment ${observation.segmentCode} is not valid for ${input.dominance} dominance"
            }
        }
        val diffusePoints = input.diffuseSmallVesselSegments.count { it.qualifies }
        return SyntaxScoreIResult(
            dominance = input.dominance,
            lesionScores = lesionScores,
            diffuseSmallVesselPoints = diffusePoints,
            totalScore = lesionScores.sumOf { it.totalPoints } + diffusePoints
        )
    }
}
