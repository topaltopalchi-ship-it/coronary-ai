package com.coronaryai.syntax

/**
 * Implements the lesion-level multiplier and modifier rules documented in the
 * SYNTAX Score I guide. This is NOT a complete score calculator: it deliberately
 * does not assign segment weights or produce a total numeric SYNTAX score.
 *
 * The result is a transparent rule breakdown for specialist review and testing.
 */
data class SyntaxLesionRuleBreakdown(
    val stenosisMultiplier: Int,
    val modifierPoints: Int,
    val modifierDetails: Map<String, Int>
)

object SyntaxLesionRuleCalculator {
    fun calculate(lesion: SyntaxLesionInput): SyntaxLesionRuleBreakdown {
        val details = linkedMapOf<String, Int>()

        lesion.chronicTotalOcclusion?.let { cto ->
            if (cto.age == SyntaxCtoAge.MORE_THAN_THREE_MONTHS ||
                cto.age == SyntaxCtoAge.UNKNOWN
            ) {
                details["cto_age_over_three_months_or_unknown"] = 1
            }
            if (cto.bluntStump) details["cto_blunt_stump"] = 1
            if (cto.bridgingCollaterals) details["cto_bridging_collaterals"] = 1
            if (cto.nonVisibleDistalSegments > 0) {
                details["cto_non_visible_distal_segments"] = cto.nonVisibleDistalSegments
            }
            when (cto.sideBranchPattern) {
                SyntaxCtoSideBranchPattern.ONLY_BELOW_1_5_MM,
                SyntaxCtoSideBranchPattern.BOTH_BELOW_AND_AT_LEAST_1_5_MM ->
                    details["cto_side_branch"] = 1
                SyntaxCtoSideBranchPattern.NONE,
                SyntaxCtoSideBranchPattern.ONLY_AT_LEAST_1_5_MM -> Unit
            }
        }

        lesion.trifurcationDiseasedSegmentCount?.let { count ->
            details["trifurcation"] = count + 2
        }

        lesion.bifurcation?.let { bifurcation ->
            val medinaPoints = when (bifurcation.medina) {
                "1,0,0", "0,1,0", "1,1,0" -> 1
                "1,1,1", "0,0,1", "1,0,1", "0,1,1" -> 2
                else -> error("Unsupported Medina pattern")
            }
            details["bifurcation_medina"] = medinaPoints
            if (bifurcation.angleBelow70Degrees) {
                details["bifurcation_angle_below_70"] = 1
            }
        }

        if (lesion.aortoOstial) details["aorto_ostial"] = 1
        if (lesion.severeProximalTortuosity) details["severe_proximal_tortuosity"] = 2
        if ((lesion.lesionLengthMm ?: 0.0) > 20.0) details["lesion_length_over_20_mm"] = 1
        if (lesion.heavyCalcification) details["heavy_calcification"] = 2
        if (lesion.thrombus) details["thrombus"] = 1

        if (lesion.diffuseDiseaseSegmentCodes.isNotEmpty()) {
            details["diffuse_disease_segments"] = lesion.diffuseDiseaseSegmentCodes.size
        }

        return SyntaxLesionRuleBreakdown(
            stenosisMultiplier = if (lesion.stenosisPercent == 100) 5 else 2,
            modifierPoints = details.values.sum(),
            modifierDetails = details.toMap()
        )
    }
}
