package com.coronaryai.syntax

/**
 * SYNTAX Score I segment weighting factors.
 *
 * Values transcribed from the published SYNTAX segment-weighting table.
 * Segments not applicable to a dominance pattern are rejected rather than
 * silently assigned a zero weight. A zero weight is explicit only for RCA
 * segments 1-3 in left dominance.
 *
 * Research implementation only; specialist verification is required.
 */
object SyntaxSegmentWeightTable {
    private val rightDominance = mapOf(
        "1" to 1.0, "2" to 1.0, "3" to 1.0, "4" to 1.0,
        "16" to 0.5, "16a" to 0.5, "16b" to 0.5, "16c" to 0.5,
        "5" to 5.0,
        "6" to 3.5, "7" to 2.5, "8" to 1.0,
        "9" to 1.0, "9a" to 1.0, "10" to 0.5, "10a" to 0.5,
        "11" to 1.5, "12" to 1.0, "12a" to 1.0, "12b" to 1.0,
        "13" to 0.5, "14" to 0.5, "14a" to 0.5, "14b" to 0.5
    )

    private val leftDominance = mapOf(
        "1" to 0.0, "2" to 0.0, "3" to 0.0,
        "5" to 6.0,
        "6" to 3.5, "7" to 2.5, "8" to 1.0,
        "9" to 1.0, "9a" to 1.0, "10" to 0.5, "10a" to 0.5,
        "11" to 2.5, "12" to 1.0, "12a" to 1.0, "12b" to 1.0,
        "13" to 1.5, "14" to 1.0, "14a" to 1.0, "14b" to 1.0,
        "15" to 1.0
    )

    fun weight(
        segmentCode: String,
        dominance: SyntaxCoronaryDominance
    ): Double? = when (dominance) {
        SyntaxCoronaryDominance.RIGHT -> rightDominance[segmentCode]
        SyntaxCoronaryDominance.LEFT -> leftDominance[segmentCode]
    }

    fun weights(
        segmentCodes: Set<String>,
        dominance: SyntaxCoronaryDominance
    ): Map<String, Double> {
        require(segmentCodes.isNotEmpty()) { "At least one diseased segment is required" }
        val ordered = segmentCodes.sortedWith(compareBy<String>({ it.toIntOrNull() ?: it.dropLast(1).toInt() }, { it }))
        return ordered.associateWith { code ->
            weight(code, dominance)
                ?: throw IllegalArgumentException(
                    "Segment $code is not applicable or has no defined weight for $dominance dominance"
                )
        }
    }

}
