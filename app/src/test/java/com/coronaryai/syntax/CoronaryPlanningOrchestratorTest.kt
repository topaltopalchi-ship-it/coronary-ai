package com.coronaryai.syntax

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CoronaryPlanningOrchestratorTest {
    private val studyId = "study-orchestrator-001"
    private val modelId = "coronary-syntax-research"
    private val revision = "sha256:" + "c".repeat(64)

    private fun inference(stenosisConfidence: Double = 0.99): AutomaticSyntaxInference {
        val modifiers = AutomaticSyntaxLesion.REQUIRED_MODIFIERS.associateWith {
            AutomaticFeatureEvidence(AutomaticFeatureEvidence.State.ABSENT, 0.99)
        }
        return AutomaticSyntaxInference(
            modelId = modelId,
            modelRevision = revision,
            sourceImageSha256 = "d".repeat(64),
            dominance = AutomaticPrediction(SyntaxCoronaryDominance.RIGHT, 0.99),
            leftCoronarySystemCovered = AutomaticPrediction(true, 0.99),
            rightCoronarySystemCovered = AutomaticPrediction(true, 0.99),
            lesionGroupingResolved = AutomaticPrediction(true, 0.99),
            lesions = listOf(
                AutomaticSyntaxLesion(
                    lesionId = "AUTO-1",
                    segmentCodes = setOf("6"),
                    stenosisPercent = AutomaticNumericPrediction(75.0, stenosisConfidence),
                    referenceVesselDiameterMm = AutomaticNumericPrediction(2.8, 0.99),
                    lesionLengthMm = AutomaticNumericPrediction(14.0, 0.99),
                    modifiers = modifiers
                )
            ),
            diffuseSmallVesselAssessmentComplete = AutomaticPrediction(true, 0.99)
        )
    }

    private fun target(
        id: String = "CABG-001",
        sourceStudyId: String = studyId,
        model: String = modelId,
        modelBuild: String = revision
    ) = CabgTargetCandidate(
        candidateId = id,
        vessel = CabgTargetVessel.LAD,
        segmentCode = "8",
        distalDiameterMm = 2.0,
        landingZoneLengthMm = 8.0,
        distalDisease = CabgEvidenceState.ABSENT,
        calcificationAtLandingZone = CabgEvidenceState.ABSENT,
        runoff = CabgRunoffAssessment.ADEQUATE,
        distalContinuityConfirmed = CabgEvidenceState.PRESENT,
        imageAdequacy = CabgEvidenceState.PRESENT,
        confidence = 0.96,
        imageCoordinates = listOf(
            CabgImageCoordinate(
                imageId = "frame-001",
                imageSha256 = "a".repeat(64),
                projection = "RAO-CAUDAL",
                x = 0.4,
                y = 0.6
            )
        ),
        modelId = model,
        modelRevision = modelBuild,
        sourceStudyId = sourceStudyId
    )

    @Test fun coordinatesSyntaxAndCabgOutputsForSameStudyAndModel() {
        val report = CoronaryPlanningOrchestrator.evaluate(
            sourceStudyId = studyId,
            inference = inference(),
            cabgCandidates = listOf(target())
        )
        assertTrue(report.syntaxResult is AutomaticSyntaxScoringResult.Scored)
        assertTrue(report.cabgOutcome is CabgPlanningOutcome.Evaluated)
        assertEquals(studyId, report.sourceStudyId)
        assertTrue(report.syntaxScored)
        assertTrue(report.cabgEvaluated)
        val score = (report.syntaxResult as AutomaticSyntaxScoringResult.Scored).score
        assertTrue("Machine-derived score must remain subject to specialist confirmation",
            score.requiresSpecialistConfirmation)
        val cabg = (report.cabgOutcome as CabgPlanningOutcome.Evaluated).report
        assertEquals(studyId, cabg.sourceStudyId)
        assertEquals(1, cabg.candidateCount)
    }

    @Test fun blocksCabgWhenTargetBelongsToAnotherStudy() {
        val report = CoronaryPlanningOrchestrator.evaluate(
            sourceStudyId = studyId,
            inference = inference(),
            cabgCandidates = listOf(target(sourceStudyId = "different-study"))
        )
        assertTrue(report.syntaxResult is AutomaticSyntaxScoringResult.Scored)
        assertTrue(report.cabgOutcome is CabgPlanningOutcome.Blocked)
        assertTrue((report.cabgOutcome as CabgPlanningOutcome.Blocked).reasons
            .contains("CABG_TARGET_SOURCE_STUDY_MISMATCH"))
    }

    @Test fun blocksCabgWhenTargetUsesDifferentModelOrRevision() {
        val differentModel = CoronaryPlanningOrchestrator.evaluate(
            sourceStudyId = studyId,
            inference = inference(),
            cabgCandidates = listOf(target(model = "other-model"))
        )
        val differentRevision = CoronaryPlanningOrchestrator.evaluate(
            sourceStudyId = studyId,
            inference = inference(),
            cabgCandidates = listOf(target(modelBuild = "sha256:" + "e".repeat(64)))
        )
        assertTrue(differentModel.cabgOutcome is CabgPlanningOutcome.Blocked)
        assertTrue((differentModel.cabgOutcome as CabgPlanningOutcome.Blocked).reasons
            .contains("CABG_TARGET_MODEL_ID_MISMATCH"))
        assertTrue(differentRevision.cabgOutcome is CabgPlanningOutcome.Blocked)
        assertTrue((differentRevision.cabgOutcome as CabgPlanningOutcome.Blocked).reasons
            .contains("CABG_TARGET_MODEL_REVISION_MISMATCH"))
    }

    @Test fun syntaxFailureDoesNotFabricateOrSuppressIndependentCabgEvidence() {
        val report = CoronaryPlanningOrchestrator.evaluate(
            sourceStudyId = studyId,
            inference = inference(stenosisConfidence = 0.4),
            cabgCandidates = listOf(target())
        )
        assertTrue(report.syntaxResult is AutomaticSyntaxScoringResult.Blocked)
        assertTrue(report.cabgOutcome is CabgPlanningOutcome.Evaluated)
    }

    @Test fun missingCabgTargetsAreReportedAsNotRequested() {
        val report = CoronaryPlanningOrchestrator.evaluate(
            sourceStudyId = studyId,
            inference = inference()
        )
        assertTrue(report.syntaxResult is AutomaticSyntaxScoringResult.Scored)
        assertTrue(report.cabgOutcome is CabgPlanningOutcome.NotRequested)
    }
}
