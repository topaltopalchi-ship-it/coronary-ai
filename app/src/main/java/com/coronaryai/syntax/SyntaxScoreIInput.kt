package com.coronaryai.syntax

enum class SyntaxCoronaryDominance { RIGHT, LEFT }

enum class SyntaxCtoAge { MORE_THAN_THREE_MONTHS, THREE_MONTHS_OR_LESS, UNKNOWN }

enum class SyntaxCtoSideBranchPattern {
    NONE, ONLY_BELOW_1_5_MM, BOTH_BELOW_AND_AT_LEAST_1_5_MM, ONLY_AT_LEAST_1_5_MM
}

data class SyntaxCtoFeatures(
    val age: SyntaxCtoAge,
    val bluntStump: Boolean,
    val bridgingCollaterals: Boolean,
    /** Count of segments not visible before the first distal segment is visualised. */
    val nonVisibleDistalSegments: Int,
    val sideBranchPattern: SyntaxCtoSideBranchPattern
) {
    init { require(nonVisibleDistalSegments >= 0) }
}

data class SyntaxBifurcationFeatures(
    val medina: String,
    val angleBelow70Degrees: Boolean
) {
    init {
        require(medina in setOf("1,0,0", "0,1,0", "1,1,0", "1,1,1", "0,0,1", "1,0,1", "0,1,1")) {
            "Unsupported Medina pattern for the SYNTAX I bifurcation table"
        }
    }
}

/**
 * Global diffuse/small-vessel observation. At least 75% of the segment length
 * must have a diameter below 2.0 mm to add one point for that segment.
 */
data class SyntaxDiffuseSmallVesselSegment(
    val segmentCode: String,
    val percentLengthBelow2mm: Double
) {
    init {
        require(segmentCode.matches(Regex("[0-9]{1,2}[a-z]?"))) { "Invalid segment label" }
        require(percentLengthBelow2mm.isFinite() && percentLengthBelow2mm in 0.0..100.0) {
            "Diffuse-disease percentage must be between 0 and 100"
        }
    }
    val qualifies: Boolean get() = percentLengthBelow2mm >= 75.0
}

data class SyntaxLesionInput(
    val lesionId: String,
    val segmentCodes: Set<String>,
    val stenosisPercent: Int,
    val referenceVesselDiameterMm: Double,
    val lesionLengthMm: Double? = null,
    val bifurcation: SyntaxBifurcationFeatures? = null,
    val trifurcationDiseasedSegmentCount: Int? = null,
    val aortoOstial: Boolean = false,
    val severeProximalTortuosity: Boolean = false,
    val heavyCalcification: Boolean = false,
    val thrombus: Boolean = false,
    val chronicTotalOcclusion: SyntaxCtoFeatures? = null
) {
    init {
        require(lesionId.isNotBlank())
        require(segmentCodes.isNotEmpty())
        require(segmentCodes.all { it.matches(Regex("[0-9]{1,2}[a-z]?")) })
        require(stenosisPercent in 50..100)
        require(referenceVesselDiameterMm.isFinite() && referenceVesselDiameterMm >= 1.5)
        require(lesionLengthMm == null || (lesionLengthMm.isFinite() && lesionLengthMm > 0.0))
        require(trifurcationDiseasedSegmentCount == null || trifurcationDiseasedSegmentCount in 1..4)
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
    val leftAndRightSystemsReviewed: Boolean,
    val lesionGroupingConfirmed: Boolean,
    val lesions: List<SyntaxLesionInput>,
    /** Global, non-lesion-specific small-vessel observations across coronary territories. */
    val diffuseSmallVesselSegments: List<SyntaxDiffuseSmallVesselSegment> = emptyList()
) {
    init {
        require(leftAndRightSystemsReviewed) { "Both left and right coronary systems must be reviewed" }
        require(lesionGroupingConfirmed) { "Lesion grouping must be specialist-confirmed" }
        require(lesions.isNotEmpty()) { "At least one eligible lesion is required" }
        require(lesions.map { it.lesionId }.distinct().size == lesions.size) { "Lesion IDs must be unique" }
        require(diffuseSmallVesselSegments.map { it.segmentCode }.distinct().size ==
            diffuseSmallVesselSegments.size) { "Diffuse/small-vessel segment codes must be unique" }
    }
}
