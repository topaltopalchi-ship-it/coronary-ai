package com.coronaryai.syntax

/**
 * Schema-versioned, image-derived inputs for a future fully automatic SYNTAX I pipeline.
 *
 * This contract deliberately separates model predictions from the legacy
 * specialist-entered SyntaxScoreIInput. It does not silently convert an
 * uncertain or missing image finding into an absent modifier.
 */
data class AutomaticFeatureEvidence(
    val state: State,
    val confidence: Double
) {
    enum class State { PRESENT, ABSENT, UNCERTAIN }

    init {
        require(confidence.isFinite() && confidence in 0.0..1.0)
    }
}

data class AutomaticNumericPrediction(
    val value: Double?,
    val confidence: Double
) {
    init {
        require(confidence.isFinite() && confidence in 0.0..1.0)
        require(value == null || value.isFinite())
    }
}


/** Structured machine evidence required when an advanced modifier is present. */
data class AutomaticCtoEvidence(
    val age: AutomaticPrediction<SyntaxCtoAge>,
    val bluntStump: AutomaticPrediction<Boolean>,
    val bridgingCollaterals: AutomaticPrediction<Boolean>,
    val nonVisibleDistalSegments: AutomaticNumericPrediction,
    val sideBranchAtOcclusion: AutomaticPrediction<Boolean>,
    val sideBranchPattern: AutomaticPrediction<SyntaxCtoSideBranchPattern>
)

data class AutomaticBifurcationEvidence(
    val medina: AutomaticPrediction<String>,
    val angleBelow70Degrees: AutomaticPrediction<Boolean>,
    val junction: AutomaticPrediction<SyntaxBifurcationJunction>,
    val distalMainVesselDiameterMm: AutomaticNumericPrediction,
    val sideBranchDiameterMm: AutomaticNumericPrediction,
    val distanceFromBifurcationPointMm: AutomaticNumericPrediction,
    val medinaSegmentOrder: List<String>
)

data class AutomaticTrifurcationEvidence(
    val junction: AutomaticPrediction<SyntaxTrifurcationJunction>,
    val diseasedSegmentCount: AutomaticNumericPrediction,
    val branchDiametersMm: List<AutomaticNumericPrediction>
)

data class AutomaticSyntaxLesion(
    val lesionId: String,
    val segmentCodes: Set<String>,
    val stenosisPercent: AutomaticNumericPrediction,
    val referenceVesselDiameterMm: AutomaticNumericPrediction,
    val lesionLengthMm: AutomaticNumericPrediction,
    /** Every declared modifier signal must be explicitly PRESENT, ABSENT, or UNCERTAIN. */
    val modifiers: Map<String, AutomaticFeatureEvidence>,
    val cto: AutomaticCtoEvidence? = null,
    val bifurcation: AutomaticBifurcationEvidence? = null,
    val trifurcation: AutomaticTrifurcationEvidence? = null,
    val aortoOstialDistanceFromOriginMm: AutomaticNumericPrediction? = null,
    val proximalBendsAtLeast90Degrees: AutomaticNumericPrediction? = null,
    val proximalBends45To89Degrees: AutomaticNumericPrediction? = null
) {
    init {
        require(lesionId.isNotBlank())
        require(segmentCodes.isNotEmpty())
        require(segmentCodes.all { it.matches(Regex("[0-9]{1,2}[a-z]?")) })
        require(modifiers.keys.all { it in REQUIRED_MODIFIERS })
    }

    companion object {
        val REQUIRED_MODIFIERS = setOf(
            "chronic_total_occlusion",
            "bifurcation",
            "trifurcation",
            "aorto_ostial",
            "severe_proximal_tortuosity",
            "heavy_calcification",
            "thrombus",
            "double_ostium"
        )
    }
}

data class AutomaticDiffuseSmallVesselFinding(
    val segmentCode: String,
    val percentLengthBelow2mm: AutomaticNumericPrediction,
    val associatedLesionId: String,
    val distalToAssociatedLesion: AutomaticPrediction<Boolean>
)

data class AutomaticSyntaxInference(
    val schemaVersion: Int = 1,
    val modelId: String,
    /** Immutable model revision or artifact digest, never a mutable tag such as latest. */
    val modelRevision: String,
    val sourceImageSha256: String,
    val dominance: AutomaticPrediction<SyntaxCoronaryDominance>,
    val leftCoronarySystemCovered: AutomaticPrediction<Boolean>,
    val rightCoronarySystemCovered: AutomaticPrediction<Boolean>,
    val lesionGroupingResolved: AutomaticPrediction<Boolean>,
    val lesions: List<AutomaticSyntaxLesion>,
    val diffuseSmallVesselAssessmentComplete: AutomaticPrediction<Boolean>,
    val diffuseSmallVesselSegments: List<AutomaticDiffuseSmallVesselFinding> = emptyList()
)

data class AutomaticPrediction<T>(
    val value: T?,
    val confidence: Double
) {
    init {
        require(confidence.isFinite() && confidence in 0.0..1.0)
    }
}

sealed class AutomaticSyntaxReadiness {
    data class Ready(
        val modelId: String,
        val modelRevision: String,
        val lesionCount: Int
    ) : AutomaticSyntaxReadiness()

    data class Blocked(val reasons: List<String>) : AutomaticSyntaxReadiness() {
        init { require(reasons.isNotEmpty()) }
    }
}

/**
 * Machine-only completeness gate. It has no specialist-approval input.
 * Passing means the prediction envelope is complete enough to enter a
 * separately validated scoring adapter; it is not itself a SYNTAX score.
 */
object AutomaticSyntaxReadinessGate {
    val DEFAULT_MIN_CONFIDENCE = 0.85

    fun evaluate(
        inference: AutomaticSyntaxInference,
        minimumConfidence: Double = DEFAULT_MIN_CONFIDENCE
    ): AutomaticSyntaxReadiness {
        require(minimumConfidence.isFinite() && minimumConfidence in 0.0..1.0)
        val reasons = mutableListOf<String>()

        if (inference.modelId.isBlank()) reasons += "MODEL_ID_MISSING"
        if (!inference.modelRevision.matches(Regex("(?:[a-fA-F0-9]{40}|sha256:[a-fA-F0-9]{64})"))) {
            reasons += "IMMUTABLE_MODEL_REVISION_REQUIRED"
        }
        if (inference.schemaVersion != 1) reasons += "UNSUPPORTED_SCHEMA_VERSION"
        if (!inference.sourceImageSha256.matches(Regex("[a-fA-F0-9]{64}"))) {
            reasons += "SOURCE_IMAGE_SHA256_INVALID"
        }

        fun <T> checkPrediction(name: String, prediction: AutomaticPrediction<T>, expected: T? = null) {
            if (prediction.value == null) reasons += "${name}_MISSING"
            else if (expected != null && prediction.value != expected) reasons += "${name}_NOT_CONFIRMED_BY_MODEL"
            if (prediction.confidence < minimumConfidence) reasons += "${name}_LOW_CONFIDENCE"
        }

        checkPrediction("DOMINANCE", inference.dominance)
        checkPrediction("LEFT_SYSTEM_COVERAGE", inference.leftCoronarySystemCovered, true)
        checkPrediction("RIGHT_SYSTEM_COVERAGE", inference.rightCoronarySystemCovered, true)
        checkPrediction("LESION_GROUPING", inference.lesionGroupingResolved, true)
        checkPrediction("DIFFUSE_SMALL_VESSEL_ASSESSMENT", inference.diffuseSmallVesselAssessmentComplete, true)

        if (inference.lesions.isEmpty()) reasons += "NO_LESIONS_DETECTED"
        if (inference.lesions.size > 12) reasons += "MORE_THAN_12_LESIONS"
        if (inference.lesions.map { it.lesionId }.distinct().size != inference.lesions.size) {
            reasons += "DUPLICATE_LESION_IDS"
        }

        inference.lesions.forEachIndexed { index, lesion ->
            val prefix = "LESION_${index + 1}"
            val stenosis = lesion.stenosisPercent
            if (stenosis.value == null || stenosis.confidence < minimumConfidence ||
                stenosis.value !in 50.0..100.0
            ) reasons += "${prefix}_STENOSIS_INVALID_OR_UNCERTAIN"

            val diameter = lesion.referenceVesselDiameterMm
            if (diameter.value == null || diameter.confidence < minimumConfidence ||
                diameter.value < 1.5
            ) reasons += "${prefix}_REFERENCE_DIAMETER_INVALID_OR_UNCERTAIN"

            val length = lesion.lesionLengthMm
            if (length.value == null || length.confidence < minimumConfidence ||
                length.value <= 0.0
            ) reasons += "${prefix}_LENGTH_INVALID_OR_UNCERTAIN"

            val missingModifiers = AutomaticSyntaxLesion.REQUIRED_MODIFIERS - lesion.modifiers.keys
            if (missingModifiers.isNotEmpty()) {
                reasons += "${prefix}_MODIFIERS_NOT_FULLY_ASSESSED"
            }
            lesion.modifiers.forEach { (modifier, evidence) ->
                if (evidence.state == AutomaticFeatureEvidence.State.UNCERTAIN ||
                    evidence.confidence < minimumConfidence
                ) reasons += "${prefix}_MODIFIER_${modifier.uppercase()}_UNCERTAIN"
            }
        }

        inference.diffuseSmallVesselSegments.forEachIndexed { index, finding ->
            val prefix = "DIFFUSE_SEGMENT_${index + 1}"
            if (finding.segmentCode.isBlank() ||
                CoronarySegmentAnatomyRegistry.lookup(finding.segmentCode, inference.dominance.value ?: SyntaxCoronaryDominance.RIGHT)
                    is CoronarySegmentLookup.Rejected
            ) reasons += "${prefix}_SEGMENT_INVALID"
            if (finding.associatedLesionId !in inference.lesions.map { it.lesionId }) {
                reasons += "${prefix}_ASSOCIATED_LESION_UNKNOWN"
            }
            val percentage = finding.percentLengthBelow2mm
            if (percentage.value == null || percentage.confidence < minimumConfidence ||
                percentage.value !in 0.0..100.0
            ) reasons += "${prefix}_PERCENTAGE_INVALID_OR_UNCERTAIN"
            checkPrediction("${prefix}_DISTAL_RELATION", finding.distalToAssociatedLesion, true)
        }

        return if (reasons.isEmpty()) {
            AutomaticSyntaxReadiness.Ready(
                modelId = inference.modelId,
                modelRevision = inference.modelRevision,
                lesionCount = inference.lesions.size
            )
        } else {
            AutomaticSyntaxReadiness.Blocked(reasons.distinct())
        }
    }
}
