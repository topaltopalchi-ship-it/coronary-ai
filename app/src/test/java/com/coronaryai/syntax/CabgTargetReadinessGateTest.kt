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

    @Test fun invalidConfidenceThresholdIsRejected() {
        assertTrue(runCatching {
            CabgTargetReadinessGate.evaluate(candidate(), 1.1)
        }.isFailure)
    }
}
