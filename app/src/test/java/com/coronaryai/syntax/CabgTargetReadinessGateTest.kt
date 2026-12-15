package com.coronaryai.syntax

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CabgTargetReadinessGateTest {
    private fun candidate(
        diameter: Double? = 2.1,
        landingLength: Double? = 8.0,
        distalDisease: CabgEvidenceState = CabgEvidenceState.ABSENT,
        calcification: CabgEvidenceState = CabgEvidenceState.ABSENT,
        runoff: CabgRunoffAssessment = CabgRunoffAssessment.ADEQUATE,
        continuity: CabgEvidenceState = CabgEvidenceState.PRESENT,
        imageAdequacy: CabgEvidenceState = CabgEvidenceState.PRESENT,
        confidence: Double = 0.96,
        coordinates: List<CabgImageCoordinate> = listOf(
            CabgImageCoordinate(
                imageId = "frame-001",
                imageSha256 = "a".repeat(64),
                projection = "RAO-CAUDAL",
                x = 0.42,
                y = 0.61
            )
        )
    ) = CabgTargetCandidate(
        candidateId = "CABG-TARGET-001",
        vessel = CabgTargetVessel.LAD,
        segmentCode = "8",
        distalDiameterMm = diameter,
        landingZoneLengthMm = landingLength,
        distalDisease = distalDisease,
        calcificationAtLandingZone = calcification,
        runoff = runoff,
        distalContinuityConfirmed = continuity,
        imageAdequacy = imageAdequacy,
        confidence = confidence,
        imageCoordinates = coordinates,
        modelId = "coronary-target-research",
        modelRevision = "sha256:" + "b".repeat(64),
        sourceStudyId = "study-test-001"
    )

    @Test fun completeEvidenceReturnsSurgeonReviewCandidate() {
        val result = CabgTargetReadinessGate.evaluate(candidate())
        assertEquals(CabgTargetStatus.CANDIDATE, result.status)
        assertEquals(listOf("EVIDENCE_COMPLETE_FOR_SURGEON_REVIEW_ONLY"), result.reasons)
    }

    @Test fun missingMeasurementsAndCoordinatesBlockCandidate() {
        val result = CabgTargetReadinessGate.evaluate(
            candidate(diameter = null, landingLength = null, coordinates = emptyList())
        )
        assertEquals(CabgTargetStatus.INSUFFICIENT_EVIDENCE, result.status)
        assertTrue(result.reasons.contains("DISTAL_DIAMETER_MISSING"))
        assertTrue(result.reasons.contains("LANDING_ZONE_LENGTH_MISSING"))
        assertTrue(result.reasons.contains("IMAGE_COORDINATES_MISSING"))
    }

    @Test fun poorRunoffIsNotRecommendedByModel() {
        val result = CabgTargetReadinessGate.evaluate(candidate(runoff = CabgRunoffAssessment.POOR))
        assertEquals(CabgTargetStatus.NOT_RECOMMENDED_BY_MODEL, result.status)
        assertTrue(result.reasons.contains("POOR_DISTAL_RUNOFF"))
    }

    @Test fun distalDiseaseOrLandingZoneCalcificationBlocksRecommendation() {
        val disease = CabgTargetReadinessGate.evaluate(
            candidate(distalDisease = CabgEvidenceState.PRESENT)
        )
        val calcium = CabgTargetReadinessGate.evaluate(
            candidate(calcification = CabgEvidenceState.PRESENT)
        )
        assertEquals(CabgTargetStatus.NOT_RECOMMENDED_BY_MODEL, disease.status)
        assertEquals(CabgTargetStatus.NOT_RECOMMENDED_BY_MODEL, calcium.status)
    }

    @Test fun uncertainAnatomyAndLowConfidenceRemainInsufficient() {
        val result = CabgTargetReadinessGate.evaluate(
            candidate(
                continuity = CabgEvidenceState.UNCERTAIN,
                imageAdequacy = CabgEvidenceState.UNCERTAIN,
                runoff = CabgRunoffAssessment.UNCERTAIN,
                confidence = 0.60
            )
        )
        assertEquals(CabgTargetStatus.INSUFFICIENT_EVIDENCE, result.status)
        assertTrue(result.reasons.contains("DISTAL_CONTINUITY_NOT_CONFIRMED"))
        assertTrue(result.reasons.contains("IMAGE_ADEQUACY_NOT_CONFIRMED"))
        assertTrue(result.reasons.contains("DISTAL_RUNOFF_UNCERTAIN"))
        assertTrue(result.reasons.contains("LOW_MODEL_CONFIDENCE"))
    }

    @Test fun imageCoordinatesAndModelProvenanceArePreserved() {
        val source = candidate()
        val result = CabgTargetReadinessGate.evaluate(source)
        assertEquals(source.imageCoordinates, result.imageCoordinates)
        assertEquals(source.modelId, result.modelId)
        assertEquals(source.modelRevision, result.modelRevision)
        assertEquals(source.sourceStudyId, result.sourceStudyId)
    }

    @Test fun mutableModelRevisionIsRejected() {
        assertTrue(runCatching {
            candidate().copy(modelRevision = "latest")
        }.isFailure)
        assertTrue(runCatching {
            candidate().copy(modelRevision = "v1.0")
        }.isFailure)
    }

    @Test fun invalidConfidenceThresholdIsRejected() {
        assertTrue(runCatching {
            CabgTargetReadinessGate.evaluate(candidate(), 1.1)
        }.isFailure)
    }

    @Test fun studyReportAggregatesTargetsWithoutAssigningGrafts() {
        val first = candidate()
        val second = first.copy(
            candidateId = "CABG-TARGET-002",
            vessel = CabgTargetVessel.RCA,
            segmentCode = "4",
            runoff = CabgRunoffAssessment.POOR
        )
        val report = CabgTargetPlanningEngine.evaluateStudy(listOf(first, second))
        assertEquals(1, report.candidateCount)
        assertEquals(1, report.notRecommendedCount)
        assertEquals(0, report.insufficientEvidenceCount)
        assertEquals("study-test-001", report.sourceStudyId)
    }

    @Test fun studyReportRejectsDuplicateCandidateIds() {
        val source = candidate()
        assertTrue(runCatching {
            CabgTargetPlanningEngine.evaluateStudy(listOf(source, source))
        }.exceptionOrNull()?.message?.contains("CABG_TARGET_DUPLICATE_CANDIDATE_IDS") == true)
    }

    @Test fun studyReportRejectsMixedSourceStudiesAndModelRevisions() {
        val source = candidate()
        val mixedStudy = source.copy(candidateId = "CABG-TARGET-002", sourceStudyId = "other-study")
        val mixedRevision = source.copy(candidateId = "CABG-TARGET-003", modelRevision = "sha256:" + "c".repeat(64))
        assertTrue(runCatching {
            CabgTargetPlanningEngine.evaluateStudy(listOf(source, mixedStudy))
        }.isFailure)
        assertTrue(runCatching {
            CabgTargetPlanningEngine.evaluateStudy(listOf(source, mixedRevision))
        }.isFailure)
    }

}
