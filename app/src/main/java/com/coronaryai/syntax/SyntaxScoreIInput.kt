package com.coronaryai.syntax

/**
 * Clinician-reviewable input contract for a future SYNTAX Score I calculator.
 *
 * This file validates documented angiographic inputs only. It deliberately does not
 * calculate a score: the complete segment-weight table and all scoring rules must
 * be implemented and verified separately before a numeric result can be exposed.
 */
enum class SyntaxCoronaryDominance { RIGHT, LEFT }

enum class SyntaxCtoAge {
    MORE_THAN_THREE_MONTHS,
    THREE_MONTHS_OR_LESS,
    UNKNOWN
}

enum class SyntaxCtoSideBranchPattern {
    NONE,
    ONLY_BELOW_1_5_MM,
    BOTH_BELOW_AND_AT_LEAST_1_5_MM,
    ONLY_AT_LEAST_1_5_MM
}

data class SyntaxCtoFeatures(
    val age: SyntaxCtoAge,
    val bluntStump: Boolean,
    val bridgingCollaterals: Boolean,
    /** Number of segments not visible before the first distal segment is seen. */
    val nonVisibleDistalSegments: Int,
    val sideBranchPattern: SyntaxCtoSideBranchPattern
) {
    init {
        require(nonVisibleDistalSegments >= 0) {
            "nonVisibleDistalSegments cannot be negative"
        }
    }
}

data class SyntaxBifurcationFeatures(
    /** Medina triplet, for example 1,1,1. */
    val medina: String,
    val angleBelow70Degrees: Boolean
) {
    init {
        require(medina in setOf("1,0,0", "0,1,0", "1,1,0", "1,1,1", "0,0,1", "1,0,1", "0,1,1")) {
            "Unsupported Medina pattern for the SYNTAX I bifurcation table"
        }
    }
}

data class SyntaxLesionInput(
    val lesionId: String,
    /** Standard SYNTAX segment labels, including subsegment labels such as 9a. */
    val segmentCodes: Set<String>,
    val stenosisPercent: Int,
    val referenceVesselDiameterMm: Double,
    val lesionLengthMm: Double? = null,
    val bifurcation: SyntaxBifurcationFeatures? = null,
    /** Number of diseased segments involved in the trifurcation (1..4). */
    val trifurcationDiseasedSegmentCount: Int? = null,
    val aortoOstial: Boolean = false,
    val severeProximalTortuosity: Boolean = false,
    val heavyCalcification: Boolean = false,
    val thrombus: Boolean = false,
    /** Segment codes meeting the official diffuse-disease definition; one point per segment. */
    val diffuseDiseaseSegmentCodes: Set<String> = emptySet(),
    val chronicTotalOcclusion: SyntaxCtoFeatures? = null
) {
    init {
        require(lesionId.isNotBlank()) { "lesionId must not be blank" }
        require(segmentCodes.isNotEmpty()) { "At least one coronary segment is required" }
        require(segmentCodes.all { it.matches(Regex("[0-9]{1,2}[a-z]?")) }) {
            "Invalid SYNTAX segment label"
        }
        require(stenosisPercent in 50..100) {
            "Only lesions with at least 50% diameter stenosis are eligible"
        }
        require(referenceVesselDiameterMm.isFinite() && referenceVesselDiameterMm >= 1.5) {
            "Reference vessel diameter must be at least 1.5 mm"
        }
        require(lesionLengthMm == null || (lesionLengthMm.isFinite() && lesionLengthMm > 0.0)) {
            "Lesion length must be positive when supplied"
        }
        require(trifurcationDiseasedSegmentCount == null ||
            trifurcationDiseasedSegmentCount in 1..4) {
            "Trifurcation diseased-segment count must be between 1 and 4"
        }
        require(diffuseDiseaseSegmentCodes.all { it.matches(Regex("[0-9]{1,2}[a-z]?")) }) {
            "Invalid diffuse-disease segment label"
        }
        require(bifurcation == null || trifurcationDiseasedSegmentCount == null) {
            "A lesion cannot be scored as both bifurcation and trifurcation"
        }
        require((stenosisPercent == 100) == (chronicTotalOcclusion != null)) {
            "A 100% occlusion requires CTO features, and CTO features require 100% stenosis"
        }
    }
}

data class SyntaxScoreIInput(
    val dominance: SyntaxCoronaryDominance,
    /** Both left and right coronary systems must be reviewed before scoring. */
    val leftAndRightSystemsReviewed: Boolean,
    /** Lesion grouping (including serial stenoses) must be confirmed by a reviewer. */
    val lesionGroupingConfirmed: Boolean,
    val lesions: List<SyntaxLesionInput>
) {
    init {
        require(leftAndRightSystemsReviewed) {
            "Both left and right coronary systems must be reviewed"
        }
        require(lesionGroupingConfirmed) {
            "Lesion grouping must be confirmed; automatic grouping is not enabled"
        }
        require(lesions.isNotEmpty()) { "At least one eligible lesion is required" }
        require(lesions.map { it.lesionId }.distinct().size == lesions.size) {
            "Lesion IDs must be unique"
        }
    }
}
