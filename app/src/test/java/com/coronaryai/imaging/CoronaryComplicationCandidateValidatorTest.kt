package com.coronaryai.imaging

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CoronaryComplicationCandidateValidatorTest {

    private fun frame(
        index: Int,
        phase: CardiacPhase? = null
    ) = ComplicationFrameEvidence(
        sourceId = "cine-1",
        frameIndex = index,
        timestampMillis = index * 40L,
        viewIdentifier = "LAO-CRA",
        cardiacPhase = phase
    )

    private fun candidate(
        type: CoronaryComplicationType,
        mode: ComplicationInputMode = ComplicationInputMode.CINE_SEQUENCE,
        frames: List<ComplicationFrameEvidence> = listOf(frame(0), frame(1)),
        extravascular: Boolean = false,
        systolic: Boolean = false,
        diastolic: Boolean = false
    ) = CoronaryComplicationCandidate(
        type = type,
        inputMode = mode,
        frames = frames,
        vesselSegmentId = "LAD-7",
        confidence = 0.87,
        positiveVisualEvidence = true,
        extravascularContrastEvidence = extravascular,
        systolicCompressionEvidence = systolic,
        diastolicReleaseEvidence = diastolic
    )

    @Test
    fun dissectionStillImageCanOnlyBecomeReviewCandidate() {
        val result = CoronaryComplicationCandidateValidator.validate(
            candidate(
                type = CoronaryComplicationType.DISSECTION,
                mode = ComplicationInputMode.STILL_IMAGE,
                frames = listOf(frame(0))
            )
        )
        assertEquals(ComplicationReviewGate.ELIGIBLE_FOR_SPECIALIST_REVIEW, result.gate)
        assertFalse(result.clinicalDiagnosisEstablished)
        assertTrue(result.researchOnly)
    }

    @Test
    fun perforationRequiresCineAndExtravascularContrastEvidence() {
        val missingLeak = CoronaryComplicationCandidateValidator.validate(
            candidate(CoronaryComplicationType.PERFORATION)
        )
        assertEquals(ComplicationReviewGate.INSUFFICIENT_TEMPORAL_EVIDENCE, missingLeak.gate)

        val withLeak = CoronaryComplicationCandidateValidator.validate(
            candidate(CoronaryComplicationType.PERFORATION, extravascular = true)
        )
        assertEquals(ComplicationReviewGate.ELIGIBLE_FOR_SPECIALIST_REVIEW, withLeak.gate)
    }

    @Test
    fun myocardialBridgeRequiresSystolicAndDiastolicPhaseEvidence() {
        val noPhaseLabels = CoronaryComplicationCandidateValidator.validate(
            candidate(
                CoronaryComplicationType.MYOCARDIAL_BRIDGE,
                systolic = true,
                diastolic = true
            )
        )
        assertEquals(ComplicationReviewGate.INSUFFICIENT_TEMPORAL_EVIDENCE, noPhaseLabels.gate)

        val phaseLabelled = CoronaryComplicationCandidateValidator.validate(
            candidate(
                CoronaryComplicationType.MYOCARDIAL_BRIDGE,
                frames = listOf(
                    frame(0, CardiacPhase.SYSTOLE),
                    frame(1, CardiacPhase.DIASTOLE)
                ),
                systolic = true,
                diastolic = true
            )
        )
        assertEquals(ComplicationReviewGate.ELIGIBLE_FOR_SPECIALIST_REVIEW, phaseLabelled.gate)
    }

    @Test
    fun rejectsMissingLocalizationAndDuplicateFrameProvenance() {
        val missingLocation = candidate(CoronaryComplicationType.DISSECTION).copy(
            vesselSegmentId = null
        )
        assertEquals(
            ComplicationReviewGate.INVALID_CANDIDATE,
            CoronaryComplicationCandidateValidator.validate(missingLocation).gate
        )

        val duplicateFrames = candidate(
            CoronaryComplicationType.DISSECTION,
            frames = listOf(frame(0), frame(0))
        )
        assertEquals(
            ComplicationReviewGate.INVALID_CANDIDATE,
            CoronaryComplicationCandidateValidator.validate(duplicateFrames).gate
        )
    }

    @Test
    fun rejectsNonFiniteConfidenceAndRiskOnlyOutput() {
        val invalidConfidence = candidate(CoronaryComplicationType.DISSECTION).copy(
            confidence = Double.NaN
        )
        assertEquals(
            ComplicationReviewGate.INVALID_CANDIDATE,
            CoronaryComplicationCandidateValidator.validate(invalidConfidence).gate
        )

        val riskOnly = candidate(CoronaryComplicationType.DISSECTION).copy(
            positiveVisualEvidence = false
        )
        assertEquals(
            ComplicationReviewGate.INVALID_CANDIDATE,
            CoronaryComplicationCandidateValidator.validate(riskOnly).gate
        )
    }
}
