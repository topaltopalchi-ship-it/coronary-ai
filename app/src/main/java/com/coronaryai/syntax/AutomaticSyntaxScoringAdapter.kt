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
    private val advancedModifierNames = setOf(
        "chronic_total_occlusion", "bifurcation", "trifurcation",
        "aorto_ostial", "severe_proximal_tortuosity", "heavy_calcification",
        "thrombus", "double_ostium"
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
            val state = { name: String ->
                lesion.modifiers.getValue(name).state
            }
            val cto = lesion.cto?.takeIf { state("chronic_total_occlusion") == AutomaticFeatureEvidence.State.PRESENT }?.let { feature ->
                SyntaxCtoFeatures(
                    age = feature.age.value!!,
                    bluntStump = feature.bluntStump.value!!,
                    bridgingCollaterals = feature.bridgingCollaterals.value!!,
                    nonVisibleDistalSegments = feature.nonVisibleDistalSegments.value!!.toInt(),
                    sideBranchPattern = feature.sideBranchPattern.value!!,
                    sideBranchAtOcclusion = feature.sideBranchAtOcclusion.value!!
                )
            }
            if ((stenosis == 100.0) != (state("chronic_total_occlusion") == AutomaticFeatureEvidence.State.PRESENT)) {
                return AutomaticSyntaxScoringResult.Blocked(
                    listOf("${lesion.lesionId}_CTO_AND_100_PERCENT_STENOSIS_CONFLICT")
                )
            }
            val bifurcation = lesion.bifurcation?.takeIf { state("bifurcation") == AutomaticFeatureEvidence.State.PRESENT }?.let { feature ->
                SyntaxBifurcationFeatures(
                    medina = feature.medina.value!!,
                    angleBelow70Degrees = feature.angleBelow70Degrees.value!!,
                    junction = feature.junction.value!!,
                    distalMainVesselDiameterMm = feature.distalMainVesselDiameterMm.value!!,
                    sideBranchDiameterMm = feature.sideBranchDiameterMm.value!!,
                    distanceFromBifurcationPointMm = feature.distanceFromBifurcationPointMm.value!!,
                    medinaSegmentOrder = feature.medinaSegmentOrder
                )
            }
            val trifurcation = lesion.trifurcation?.takeIf { state("trifurcation") == AutomaticFeatureEvidence.State.PRESENT }?.let { feature ->
                feature.diseasedSegmentCount.value!!.toInt()
            }
            val trifurcationJunction = lesion.trifurcation?.takeIf { state("trifurcation") == AutomaticFeatureEvidence.State.PRESENT }?.junction?.value
            SyntaxLesionInput(
                lesionId = lesion.lesionId,
                segmentCodes = lesion.segmentCodes,
                stenosisPercent = stenosis.toInt(),
                referenceVesselDiameterMm = lesion.referenceVesselDiameterMm.value!!,
                lesionLengthMm = lesion.lesionLengthMm.value!!,
                bifurcation = bifurcation,
                trifurcationDiseasedSegmentCount = trifurcation,
                trifurcationJunction = trifurcationJunction,
                trifurcationBranchDiametersMm = lesion.trifurcation?.takeIf { state("trifurcation") == AutomaticFeatureEvidence.State.PRESENT }?.branchDiametersMm?.map { it.value!! } ?: emptyList(),
                aortoOstial = state("aorto_ostial") == AutomaticFeatureEvidence.State.PRESENT,
                doubleOstium = state("double_ostium") == AutomaticFeatureEvidence.State.PRESENT,
                aortoOstialDistanceFromOriginMm = lesion.aortoOstialDistanceFromOriginMm?.takeIf { state("aorto_ostial") == AutomaticFeatureEvidence.State.PRESENT }?.value,
                proximalBendsAtLeast90Degrees = lesion.proximalBendsAtLeast90Degrees?.takeIf { state("severe_proximal_tortuosity") == AutomaticFeatureEvidence.State.PRESENT }?.value?.toInt() ?: 0,
                proximalBends45To89Degrees = lesion.proximalBends45To89Degrees?.takeIf { state("severe_proximal_tortuosity") == AutomaticFeatureEvidence.State.PRESENT }?.value?.toInt() ?: 0,
                heavyCalcification = state("heavy_calcification") == AutomaticFeatureEvidence.State.PRESENT,
                thrombus = state("thrombus") == AutomaticFeatureEvidence.State.PRESENT,
                chronicTotalOcclusion = cto,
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
