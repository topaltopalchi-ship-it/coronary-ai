package com.coronaryai.syntax

import kotlin.math.abs

sealed class AutomaticSyntaxScoringResult {
    data class Scored(
        val score: SyntaxScoreIResult,
        val modelId: String,
        val modelRevision: String,
        val sourceImageSha256: String
    ) : AutomaticSyntaxScoringResult()

    data class Blocked(val reasons: List<String>) : AutomaticSyntaxScoringResult()
}

/**
 * First scoring adapter for the automatic pipeline.
 *
 * It deliberately supports the uncomplicated lesion subset only. Advanced
 * SYNTAX modifiers are not fabricated or defaulted: if any is predicted
 * present, this adapter blocks until its complete structured model evidence
 * and validated mapping are implemented.
 */
object AutomaticSyntaxScoringAdapter {
    private val notYetMappedModifiers = setOf(
        "chronic_total_occlusion",
        "bifurcation",
        "trifurcation",
        "aorto_ostial",
        "severe_proximal_tortuosity",
        "heavy_calcification",
        "thrombus",
        "double_ostium"
    )

    fun calculate(
        inference: AutomaticSyntaxInference,
        minimumConfidence: Double = AutomaticSyntaxReadinessGate.DEFAULT_MIN_CONFIDENCE
    ): AutomaticSyntaxScoringResult {
        when (val readiness = AutomaticSyntaxReadinessGate.evaluate(inference, minimumConfidence)) {
            is AutomaticSyntaxReadiness.Blocked ->
                return AutomaticSyntaxScoringResult.Blocked(readiness.reasons)
            is AutomaticSyntaxReadiness.Ready -> Unit
        }

        val unsupported = inference.lesions.flatMap { lesion ->
            lesion.modifiers.filter { (name, evidence) ->
                name in notYetMappedModifiers && evidence.state == AutomaticFeatureEvidence.State.PRESENT
            }.keys.map { "${lesion.lesionId}_${it.uppercase()}_MAPPING_NOT_IMPLEMENTED" }
        }
        if (unsupported.isNotEmpty()) return AutomaticSyntaxScoringResult.Blocked(unsupported)

        val invalidStenosisPrecision = inference.lesions.filter { lesion ->
            val value = lesion.stenosisPercent.value ?: return@filter true
            abs(value - value.toInt().toDouble()) > 0.01
        }
        if (invalidStenosisPrecision.isNotEmpty()) {
            return AutomaticSyntaxScoringResult.Blocked(
                invalidStenosisPrecision.map { "${it.lesionId}_STENOSIS_MUST_BE_INTEGER_PERCENT" }
            )
        }

        val lesions = inference.lesions.map { lesion ->
            val stenosis = lesion.stenosisPercent.value!!
            val ctoState = lesion.modifiers.getValue("chronic_total_occlusion").state
            if ((stenosis == 100.0) != (ctoState == AutomaticFeatureEvidence.State.PRESENT)) {
                return AutomaticSyntaxScoringResult.Blocked(
                    listOf("${lesion.lesionId}_CTO_AND_100_PERCENT_STENOSIS_CONFLICT")
                )
            }
            SyntaxLesionInput(
                lesionId = lesion.lesionId,
                segmentCodes = lesion.segmentCodes,
                stenosisPercent = stenosis.toInt(),
                referenceVesselDiameterMm = lesion.referenceVesselDiameterMm.value!!,
                lesionLengthMm = lesion.lesionLengthMm.value!!,
                bifurcation = null,
                trifurcationDiseasedSegmentCount = null,
                trifurcationJunction = null,
                aortoOstial = false,
                doubleOstium = false,
                proximalBendsAtLeast90Degrees = 0,
                proximalBends45To89Degrees = 0,
                heavyCalcification = false,
                thrombus = false,
                chronicTotalOcclusion = null,
                modifierAssessmentComplete = true
            )
        }

        val diffuse = inference.diffuseSmallVesselSegments.map { finding ->
            SyntaxDiffuseSmallVesselSegment(
                segmentCode = finding.segmentCode,
                percentLengthBelow2mm = finding.percentLengthBelow2mm.value!!,
                associatedLesionId = finding.associatedLesionId,
                confirmedDistalToAssociatedLesion = true
            )
        }

        return try {
            val input = SyntaxScoreIInput(
                dominance = inference.dominance.value!!,
                leftAndRightSystemsReviewed = true,
                lesionGroupingConfirmed = true,
                lesions = lesions,
                diffuseSmallVesselSegments = diffuse,
                assessmentSource = SyntaxAssessmentSource.AUTOMATIC_MODEL
            )
            val score = SyntaxScoreICalculator.calculate(input)
            AutomaticSyntaxScoringResult.Scored(
                score = score,
                modelId = inference.modelId,
                modelRevision = inference.modelRevision,
                sourceImageSha256 = inference.sourceImageSha256
            )
        } catch (error: IllegalArgumentException) {
            AutomaticSyntaxScoringResult.Blocked(
                listOf("AUTOMATIC_SYNTAX_INPUT_REJECTED: ${error.message ?: "invalid input"}")
            )
        }
    }
}
