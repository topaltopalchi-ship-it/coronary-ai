package com.coronaryai.cabg

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CabgTargetReadinessGateTest {
    private fun point(id: String, x: Double, y: Double) = CabgImagePoint(
        imageId = id,
        imageSha256 = "a".repeat(64),
        projection = "RAO 30 / CAU 20",
        x = x,
        y = y
    )

    private fun candidate() = CabgTargetCandidate(
        candidateId = "CABG-LAD-1",
        territory = CabgCoronaryTerritory.LAD,
        targetSegmentCode = "8",
        imageEvidence = listOf(point("cine-001", 0.42, 0.61)),
        distalLandingZoneStart = point("cine-001", 0.43, 0.62),
        distalLandingZoneEnd = point("cine-001", 0.48, 0.66),
        distalVesselDiameterMm = 2.1,
        visibleLandingZoneLengthMm = 8.0,
        distalDisease = CabgEvidenceState.ABSENT,
        distalCalcification = CabgEvidenceState.ABSENT,
        runoff = CabgRunoff.GOOD,
        imageAdequacy = CabgImageAdequacy.ADEQUATE,
        myocardialTerritoryEvidence = CabgEvidenceState.PRESENT,
        ischemiaOrViabilityEvidence = CabgEvidenceState.PRESENT,
        competitiveFlowRisk = CabgEvidenceState.ABSENT,
        distalBedBeyondCtoVisible = CabgEvidenceState.PRESENT,
        confidence = 0.96,
        modelId = "cabg-target-research",
        modelRevision = "sha256:" + "b".repeat(64),
        sourceStudyId = "study-001"
    )

    @Test
    fun completeTraceableHighConfidenceTargetIsOnlyACandidate() {
        val result = CabgTargetReadinessGate.assess(candidate())
        assertEquals(CabgTargetStatus.CANDIDATE, result.status)
        assertTrue(result.blockers.isEmpty())
    }

    @Test
    fun missingLandingZoneAndPoorRunoffBlockCandidate() {
        val result = CabgTargetReadinessGate.assess(
            candidate().copy(
                distalLandingZoneStart = null,
                distalLandingZoneEnd = null,
                runoff = CabgRunoff.POOR
            )
        )
        assertEquals(CabgTargetStatus.INSUFFICIENT_EVIDENCE, result.status)
        assertTrue(result.blockers.contains("LANDING_ZONE_COORDINATES_MISSING"))
        assertTrue(result.blockers.contains("POOR_DISTAL_RUNOFF"))
    }

    @Test
    fun uncertainImageOrCompetitiveFlowBlocksCandidate() {
        val result = CabgTargetReadinessGate.assess(
            candidate().copy(
                imageAdequacy = CabgImageAdequacy.NOT_ASSESSABLE,
                competitiveFlowRisk = CabgEvidenceState.UNCERTAIN
            )
        )
        assertEquals(CabgTargetStatus.INSUFFICIENT_EVIDENCE, result.status)
        assertTrue(result.blockers.contains("IMAGE_ADEQUACY_NOT_CONFIRMED"))
        assertTrue(result.blockers.contains("COMPETITIVE_FLOW_RISK_UNCERTAIN"))
    }

    @Test
    fun lowConfidenceAndSmallDistalVesselAreBlocked() {
        val result = CabgTargetReadinessGate.assess(
            candidate().copy(distalVesselDiameterMm = 1.2, confidence = 0.60)
        )
        assertEquals(CabgTargetStatus.INSUFFICIENT_EVIDENCE, result.status)
        assertTrue(result.blockers.contains("DISTAL_DIAMETER_INSUFFICIENT_OR_UNKNOWN"))
        assertTrue(result.blockers.contains("MODEL_CONFIDENCE_BELOW_THRESHOLD"))
    }

    @Test
    fun invalidCoordinatesAreRejectedAtConstruction() {
        val valid = candidate()
        val invalidPoint = runCatching { point("cine-001", 1.2, 0.5) }
        assertTrue(invalidPoint.isFailure)
        assertEquals("CABG-LAD-1", valid.candidateId)
    }

    @Test
    fun invalidMinimumConfidenceIsRejected() {
        assertTrue(runCatching {
            CabgTargetReadinessGate.assess(candidate(), 1.1)
        }.isFailure)
    }
}
