package com.coronaryai.syntax

/**
 * Anatomical territory lookup for the SYNTAX I segment nomenclature.
 *
 * This registry labels segment territories only. It does not derive segments
 * from pixels, establish lesion presence, or infer coronary dominance.
 * Dominance and segment assignment must be specialist-confirmed.
 */
enum class CoronarySegmentTerritory {
    RCA,
    LEFT_MAIN,
    LAD,
    RAMUS_INTERMEDIUS,
    LCX,
    PDA,
    POSTEROLATERAL
}

sealed class CoronarySegmentLookup {
    data class Accepted(val segmentCode: String, val territory: CoronarySegmentTerritory) :
        CoronarySegmentLookup()

    data class Rejected(val reason: String) : CoronarySegmentLookup()
}

object CoronarySegmentAnatomyRegistry {
    private val rcaSegments = setOf("1", "2", "3")
    private val ladSegments = setOf("6", "7", "8", "9", "9a", "10", "10a")
    private val lcxSegments = setOf("11", "12a", "12b", "13")
    private val leftPosterolateralSegments = setOf("14", "14a", "14b")

    /**
     * Resolves one explicitly supplied segment code under a confirmed dominance pattern.
     * A segment not applicable to that pattern is rejected rather than guessed.
     */
    fun lookup(
        segmentCode: String,
        dominance: SyntaxCoronaryDominance
    ): CoronarySegmentLookup {
        val code = segmentCode.trim().lowercase()
        val territory = when {
            code in rcaSegments -> CoronarySegmentTerritory.RCA
            code == "5" -> CoronarySegmentTerritory.LEFT_MAIN
            code in ladSegments -> CoronarySegmentTerritory.LAD
            code == "12" -> CoronarySegmentTerritory.RAMUS_INTERMEDIUS
            code in lcxSegments -> CoronarySegmentTerritory.LCX
            code in leftPosterolateralSegments -> CoronarySegmentTerritory.POSTEROLATERAL
            dominance == SyntaxCoronaryDominance.RIGHT && code == "4" ->
                CoronarySegmentTerritory.PDA
            dominance == SyntaxCoronaryDominance.RIGHT && code in setOf("16", "16a", "16b", "16c") ->
                CoronarySegmentTerritory.POSTEROLATERAL
            dominance == SyntaxCoronaryDominance.LEFT && code == "15" ->
                CoronarySegmentTerritory.PDA
            else -> null
        }
        return if (territory == null) {
            CoronarySegmentLookup.Rejected(
                "Segment '$segmentCode' is unknown or not applicable to $dominance dominance."
            )
        } else {
            CoronarySegmentLookup.Accepted(code, territory)
        }
    }

    /** Validates a specialist-entered segment list without inferring anatomy from image pixels. */
    fun validateAssignments(
        segmentCodes: Set<String>,
        dominance: SyntaxCoronaryDominance
    ): List<CoronarySegmentLookup.Rejected> {
        if (segmentCodes.isEmpty()) {
            return listOf(CoronarySegmentLookup.Rejected("At least one segment must be supplied."))
        }
        return segmentCodes.mapNotNull { code ->
            lookup(code, dominance) as? CoronarySegmentLookup.Rejected
        }
    }
}
