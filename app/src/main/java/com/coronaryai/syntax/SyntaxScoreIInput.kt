package com.coronaryai.syntax

enum class SyntaxCoronaryDominance { RIGHT, LEFT }

enum class SyntaxAssessmentSource { SPECIALIST_REVIEW, AUTOMATIC_MODEL }

enum class SyntaxCtoAge { MORE_THAN_THREE_MONTHS, THREE_MONTHS_OR_LESS, UNKNOWN }

enum class SyntaxCtoSideBranchPattern {
    NONE, ONLY_BELOW_1_5_MM, BOTH_BELOW_AND_AT_LEAST_1_5_MM, ONLY_AT_LEAST_1_5_MM
}

data class SyntaxCtoFeatures(
    val age: SyntaxCtoAge,
    val bluntStump: Boolean,
    val bridgingCollaterals: Boolean,
    /** Number of segments not visualised beyond the occlusion before the first distal segment is seen. */
    val nonVisibleDistalSegments: Int,
    val sideBranchPattern: SyntaxCtoSideBranchPattern,
    /** Explicit confirmation that a side branch arises at the occlusion site. */
    val sideBranchAtOcclusion: Boolean = false
) {
    init {
        require(nonVisibleDistalSegments >= 0)
        require(
            if (sideBranchAtOcclusion) sideBranchPattern != SyntaxCtoSideBranchPattern.NONE
            else sideBranchPattern == SyntaxCtoSideBranchPattern.NONE
        ) {
            "A CTO side-branch diameter pattern must agree with explicit presence or absence of a branch at the occlusion"
        }
    }
}

enum class SyntaxBifurcationJunction(val medinaSegmentCodes: List<String>) {
    LM_LAD_LCX(listOf("5", "6", "11")),
    LAD_PROX_MID_D1(listOf("6", "7", "9")),
    LAD_MID_APICAL_D2(listOf("7", "8", "10")),
    LCX_PROX_DISTAL_OM(listOf("11", "13", "12a")),
    LCX_DISTAL_LPL(listOf("13", "14", "14a")),
    RCA_DISTAL_PDA_PL(listOf("3", "4", "16")),
    LCX_LEFT_DOM_PDA(listOf("13", "14", "15"));

    val segmentCodes: Set<String> get() = medinaSegmentCodes.toSet()
}

enum class SyntaxTrifurcationJunction(val segmentCodes: Set<String>) {
    RCA_PDA_PL(setOf("3", "4", "16", "16a")),
    LM_LAD_LCX_INTERMEDIATE(setOf("5", "6", "11", "12")),
    LCX_OM_DISTAL(setOf("11", "12a", "12b", "13")),
    LAD_PROX_MID_D1_D1A(setOf("6", "7", "9", "9a")),
    LAD_MID_APICAL_D2_D2A(setOf("7", "8", "10", "10a"))
}

data class SyntaxBifurcationFeatures(
    val medina: String,
    val angleBelow70Degrees: Boolean,
    val junction: SyntaxBifurcationJunction,
    /** Measured diameter of the distal main daughter branch, in mm. */
    val distalMainVesselDiameterMm: Double? = null,
    /** Measured diameter of the smaller daughter branch designated as side branch, in mm. */
    val sideBranchDiameterMm: Double? = null,
    /** Measured distance from lesion to bifurcation point; scoring threshold is 3 mm. */
    val distanceFromBifurcationPointMm: Double? = null,
    /**
     * Medina order is proximal main, distal main, side branch.
     * For the left main, the specialist may designate either LAD or LCX as side branch
     * according to calibre; the default order is 5/6/11.
     */
    val medinaSegmentOrder: List<String> = junction.medinaSegmentCodes
) {
    init {
        require(medina in setOf("1,0,0", "0,1,0", "1,1,0", "1,1,1", "0,0,1", "1,0,1", "0,1,1")) {
            "Unsupported Medina pattern for the SYNTAX I bifurcation table"
        }
        require(distanceFromBifurcationPointMm != null &&
            distanceFromBifurcationPointMm.isFinite() &&
            distanceFromBifurcationPointMm in 0.0..3.0
        ) { "Bifurcation scoring requires a measured lesion distance within 3 mm" }
        require(distalMainVesselDiameterMm != null &&
            distalMainVesselDiameterMm.isFinite() && distalMainVesselDiameterMm >= 1.5
        ) { "Bifurcation distal main branch must be measured and at least 1.5 mm" }
        require(sideBranchDiameterMm != null &&
            sideBranchDiameterMm.isFinite() && sideBranchDiameterMm >= 1.5
        ) { "Bifurcation side branch must be measured and at least 1.5 mm" }
        require(sideBranchDiameterMm <= distalMainVesselDiameterMm) {
            "The smaller daughter branch must be designated as the Medina side branch"
        }
        require(
            medinaSegmentOrder == junction.medinaSegmentCodes ||
                (junction == SyntaxBifurcationJunction.LM_LAD_LCX &&
                    medinaSegmentOrder == listOf("5", "11", "6"))
        ) {
            "Medina order must follow the recognised junction; left main allows LAD/LCX side-branch designation by calibre"
        }
    }
}

/**
 * Global diffuse/small-vessel observation. At least 75% of the segment length
 * must have a diameter below 2.0 mm to add one point for that segment.
 */
data class SyntaxDiffuseSmallVesselSegment(
    val segmentCode: String,
    val percentLengthBelow2mm: Double,
    /** Lesion associated with this distal segment. */
    val associatedLesionId: String,
    /** Explicit model or reviewer evidence that this segment is distal to the associated lesion. */
    val confirmedDistalToAssociatedLesion: Boolean
) {
    init {
        require(segmentCode.matches(Regex("[0-9]{1,2}[a-z]?"))) { "Invalid segment label" }
        require(confirmedDistalToAssociatedLesion) {
            "Diffuse/small-vessel points require evidence that the segment is distal to its associated lesion"
        }
        require(percentLengthBelow2mm.isFinite() && percentLengthBelow2mm in 0.0..100.0) {
            "Diffuse-disease percentage must be between 0 and 100"
        }
        require(associatedLesionId.isNotBlank()) {
            "A diffuse small-vessel segment must be linked to the lesion proximal to it"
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
    val trifurcationJunction: SyntaxTrifurcationJunction? = null,
    /** Measured diameters of all three daughter branches defining the trifurcation, in mm. */
    val trifurcationBranchDiametersMm: List<Double> = emptyList(),
    val aortoOstial: Boolean = false,
    val doubleOstium: Boolean = false,
    /** Measured distance from the coronary ostium, required when aorto-ostial is selected. */
    val aortoOstialDistanceFromOriginMm: Double? = null,
    /** Count of bends of at least 90 degrees proximal to the lesion. */
    val proximalBendsAtLeast90Degrees: Int = 0,
    /** Count of bends from 45 degrees inclusive to below 90 degrees proximal to the lesion. */
    val proximalBends45To89Degrees: Int = 0,
    val heavyCalcification: Boolean = false,
    val thrombus: Boolean = false,
    val chronicTotalOcclusion: SyntaxCtoFeatures? = null,
    /** Legacy manual-workflow flag retained for source compatibility. */
    val modifierAssessmentConfirmed: Boolean = false,
    /** True when every scoring modifier has explicit evidence, whether model-derived or specialist-entered. */
    val modifierAssessmentComplete: Boolean = modifierAssessmentConfirmed
) {
    /** Official severe proximal tortuosity threshold: >=1 bend >=90°, or >=3 bends from 45° to <90°. */
    val hasSevereProximalTortuosity: Boolean
        get() = proximalBendsAtLeast90Degrees >= 1 || proximalBends45To89Degrees >= 3

    init {
        require(lesionId.isNotBlank())
        require(segmentCodes.isNotEmpty())
        require(segmentCodes.all { it.matches(Regex("[0-9]{1,2}[a-z]?")) })
        require(stenosisPercent in 50..100)
        require(referenceVesselDiameterMm.isFinite() && referenceVesselDiameterMm >= 1.5)
        require(proximalBendsAtLeast90Degrees >= 0 && proximalBends45To89Degrees >= 0) {
            "Proximal coronary bend counts cannot be negative"
        }
        require(lesionLengthMm == null || (lesionLengthMm.isFinite() && lesionLengthMm > 0.0))
        require(trifurcationDiseasedSegmentCount == null || trifurcationDiseasedSegmentCount in 1..4)
        require((trifurcationDiseasedSegmentCount == null) == (trifurcationJunction == null)) {
            "A trifurcation score requires its recognised anatomical junction"
        }
        if (trifurcationJunction != null) {
            val diseasedTrifurcationSegments = segmentCodes.filter { it in trifurcationJunction.segmentCodes }.toSet()
            require(diseasedTrifurcationSegments.size == trifurcationDiseasedSegmentCount) {
                "Trifurcation count must match diseased segments at the selected junction"
            }
            require(trifurcationBranchDiametersMm.size == 3) {
                "A recognised trifurcation requires specialist-measured diameters for all three daughter branches"
            }
            require(trifurcationBranchDiametersMm.all { diameter ->
                diameter.isFinite() && diameter >= 1.5
            }) {
                "All three daughter branches defining a trifurcation must measure at least 1.5 mm"
            }
        } else {
            require(trifurcationBranchDiametersMm.isEmpty()) {
                "Trifurcation branch diameters require a recognised trifurcation junction"
            }
        }
        require(bifurcation == null || segmentCodes.any { it in bifurcation.junction.segmentCodes }) {
            "Bifurcation lesion segments must involve the selected recognised junction"
        }
        bifurcation?.let { feature ->
            val medinaBits = feature.medina.split(",").map { it == "1" }
            require(medinaBits.size == 3 && medinaBits.indices.all { index ->
                medinaBits[index] == (feature.medinaSegmentOrder[index] in segmentCodes)
            }) {
                "Medina triplet must match the diseased proximal main, distal main and side-branch segments"
            }
        }
        require(!doubleOstium || aortoOstial) {
            "Double-ostium flag is only meaningful for an aorto-ostial lesion"
        }
        if (aortoOstial) {
            require(aortoOstialDistanceFromOriginMm != null &&
                aortoOstialDistanceFromOriginMm.isFinite() &&
                aortoOstialDistanceFromOriginMm in 0.0..3.0
            ) {
                "Aorto-ostial scoring requires a specialist-measured distance within 3 mm of the coronary origin"
            }
            val allowedOstialSegments = if (doubleOstium) setOf("6", "11")
                else setOf("1", "5")
            require(segmentCodes.any { it in allowedOstialSegments }) {
                "Aorto-ostial feature is only valid at the recognised coronary origin for the selected ostium pattern"
            }
        } else {
            require(aortoOstialDistanceFromOriginMm == null) {
                "Ostial distance must only be supplied when an aorto-ostial lesion is selected"
            }
        }
        require(bifurcation == null || trifurcationDiseasedSegmentCount == null) {
            "A lesion cannot be scored as both bifurcation and trifurcation"
        }
        require((stenosisPercent == 100) == (chronicTotalOcclusion != null)) {
            "A 100% occlusion requires CTO features, and CTO features require 100% stenosis"
        }
        chronicTotalOcclusion?.let { cto ->
            if (cto.sideBranchAtOcclusion &&
                cto.sideBranchPattern in setOf(
                    SyntaxCtoSideBranchPattern.BOTH_BELOW_AND_AT_LEAST_1_5_MM,
                    SyntaxCtoSideBranchPattern.ONLY_AT_LEAST_1_5_MM
                )
            ) {
                require(bifurcation != null) {
                    "A CTO with a side branch at least 1.5 mm requires a recognised bifurcation assessment"
                }
            }
        }
    }
}

data class SyntaxScoreIInput(
    val dominance: SyntaxCoronaryDominance,
    /** Completeness flag: for AUTOMATIC_MODEL this means both coronary systems have sufficient model coverage, not human review. */
    val leftAndRightSystemsReviewed: Boolean,
    /** Resolution flag: for AUTOMATIC_MODEL this means no unresolved candidate lesion grouping remains. */
    val lesionGroupingConfirmed: Boolean,
    val lesions: List<SyntaxLesionInput>,
    /** Global, non-lesion-specific small-vessel observations across coronary territories. */
    val diffuseSmallVesselSegments: List<SyntaxDiffuseSmallVesselSegment> = emptyList(),
    /** Optional measured separation audit for candidate serial-lesion pairs. */
    val lesionSeparationReviews: List<SyntaxLesionSeparationReview> = emptyList(),
    /** Provenance for the completeness and modifier evidence above. */
    val assessmentSource: SyntaxAssessmentSource = SyntaxAssessmentSource.SPECIALIST_REVIEW
) {
    init {
        require(leftAndRightSystemsReviewed) { "Both left and right coronary systems must have complete coverage" }
        require(lesionGroupingConfirmed) { "Lesion grouping must be resolved before scoring" }
        require(lesions.isNotEmpty()) { "At least one eligible lesion is required" }
        require(lesions.size <= 12) { "SYNTAX I accepts no more than 12 lesions in one score" }
        val invalidLesionSegments = lesions.flatMap { lesion ->
            CoronarySegmentAnatomyRegistry.validateAssignments(lesion.segmentCodes, dominance)
                .map { "${lesion.lesionId}: ${it.reason}" }
        }
        require(invalidLesionSegments.isEmpty()) {
            "Lesion segment assignment is inconsistent with confirmed coronary dominance: " +
                invalidLesionSegments.joinToString("; ")
        }
        require(lesions.map { it.lesionId }.distinct().size == lesions.size) { "Lesion IDs must be unique" }
        require(lesions.none { it.bifurcation?.junction == SyntaxBifurcationJunction.LCX_LEFT_DOM_PDA } ||
            dominance == SyntaxCoronaryDominance.LEFT) {
            "The 13/14/15 bifurcation junction is specific to left dominance"
        }
        require(lesions.none { it.trifurcationJunction == SyntaxTrifurcationJunction.RCA_PDA_PL } ||
            dominance == SyntaxCoronaryDominance.RIGHT) {
            "The RCA/PDA/posterolateral trifurcation is not scored in left dominance"
        }
        require(diffuseSmallVesselSegments.map { it.segmentCode }.distinct().size ==
            diffuseSmallVesselSegments.size) { "Diffuse/small-vessel segment codes must be unique" }
        require(diffuseSmallVesselSegments.all { observation ->
            CoronarySegmentAnatomyRegistry.lookup(observation.segmentCode, dominance) is CoronarySegmentLookup.Accepted
        }) {
            "Diffuse/small-vessel segment must be recognised under the confirmed coronary dominance"
        }
        require(diffuseSmallVesselSegments.all { observation ->
            lesions.any { it.lesionId == observation.associatedLesionId }
        }) {
            "Every diffuse small-vessel observation must reference a known associated lesion"
        }
        SyntaxLesionGroupingReviewer.validateReviews(
            lesions.map { it.lesionId }.toSet(),
            lesionSeparationReviews
        )
    }
}
