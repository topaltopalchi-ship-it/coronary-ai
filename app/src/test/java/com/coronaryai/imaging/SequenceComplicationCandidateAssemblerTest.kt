package com.coronaryai.imaging

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SequenceComplicationCandidateAssemblerTest {
    private fun frames() = listOf(
        ComplicationFrameEvidence("cine-source", 10, 100L, "LAO-CRA"),
        ComplicationFrameEvidence("cine-source", 11, 140L, "LAO-CRA")
    )

    private fun label(frame: ComplicationFrameEvidence, phase: CardiacPhase) =
        CardiacPhaseFrameLabel(
            sourceId = frame.sourceId,
            frameIndex = frame.frameIndex,
            timestampMillis = frame.timestampMillis,
            viewIdentifier = frame.viewIdentifier,
            phase = phase
        )

    @Test
    fun assemblesStillImageDissectionForSpecialistReviewOnly() {
        val result = SequenceComplicationCandidateAssembler.assembleSelectedFrames(
            selectedFrames = listOf(frames().first()),
            type = CoronaryComplicationType.DISSECTION,
            inputMode = ComplicationInputMode.STILL_IMAGE,
            vesselSegmentId = "LAD-7",
            confidence = 0.72,
            positiveVisualEvidence = true
        )
        assertTrue(result is ComplicationCandidateAssemblyResult.Accepted)
        val accepted = result as ComplicationCandidateAssemblyResult.Accepted
        assertEquals(ComplicationComplicationType.DISSECTION, accepted.candidate.type)
        assertTrue(accepted.validation.researchOnly)
        assertFalse(accepted.validation.clinicalDiagnosisEstablished)
    }

    @Test
    fun assemblesPerforationOnlyWithExplicitExtravascularEvidence() {
        val result = SequenceComplicationCandidateAssembler.assembleSelectedFrames(
            selectedFrames = frames(),
            type = CoronaryComplicationType.PERFORATION,
            inputMode = ComplicationInputMode.CINE_SEQUENCE,
            vesselSegmentId = "RCA-2",
            confidence = 0.81,
            positiveVisualEvidence = true,
            extravascularContrastEvidence = true
        )
        assertTrue(result is ComplicationCandidateAssemblyResult.Accepted)
    }

    @Test
    fun requiresMatchedSystolicAndDiastolicLabelsForBridge() {
        val selected = frames()
        val accepted = SequenceComplicationCandidateAssembler.assembleSelectedFrames(
            selectedFrames = selected,
            type = CoronaryComplicationType.MYOCARDIAL_BRIDGE,
            inputMode = ComplicationInputMode.CINE_SEQUENCE,
            vesselSegmentId = "LAD-6",
            confidence = 0.65,
            positiveVisualEvidence = true,
            cardiacPhaseLabels = listOf(
                label(selected[0], CardiacPhase.SYSTOLE),
                label(selected[1], CardiacPhase.DIASTOLE)
            ),
            systolicCompressionEvidence = true,
            diastolicReleaseEvidence = true
        )
        assertTrue(accepted is ComplicationCandidateAssemblyResult.Accepted)

        val missingPhase = SequenceComplicationCandidateAssembler.assembleSelectedFrames(
            selectedFrames = selected,
            type = CoronaryComplicationType.MYOCARDIAL_BRIDGE,
            inputMode = ComplicationInputMode.CINE_SEQUENCE,
            vesselSegmentId = "LAD-6",
            confidence = 0.65,
            positiveVisualEvidence = true,
            cardiacPhaseLabels = listOf(label(selected[0], CardiacPhase.SYSTOLE)),
            systolicCompressionEvidence = true,
            diastolicReleaseEvidence = true
        )
        assertTrue(missingPhase is ComplicationCandidateAssemblyResult.Rejected)
    }

    @Test
    fun rejectsLabelsForFramesOutsideSelectedInferenceSet() {
        val outside = CardiacPhaseFrameLabel(
            sourceId = "other-source",
            frameIndex = 99,
            timestampMillis = 999L,
            viewIdentifier = "RAO-CAU",
            phase = CardiacPhase.SYSTOLE
        )
        val result = SequenceComplicationCandidateAssembler.assembleSelectedFrames(
            selectedFrames = frames(),
            type = CoronaryComplicationType.MYOCARDIAL_BRIDGE,
            inputMode = ComplicationInputMode.CINE_SEQUENCE,
            vesselSegmentId = "LAD-6",
            confidence = 0.65,
            positiveVisualEvidence = true,
            cardiacPhaseLabels = listOf(outside),
            systolicCompressionEvidence = true,
            diastolicReleaseEvidence = true
        )
        assertTrue(result is ComplicationCandidateAssemblyResult.Rejected)
    }

    @Test
    fun rejectsDuplicateSelectedFramesAndUnlocalizedCandidates() {
        val duplicate = frames().first()
        val duplicateResult = SequenceComplicationCandidateAssembler.assembleSelectedFrames(
            selectedFrames = listOf(duplicate, duplicate),
            type = CoronaryComplicationType.DISSECTION,
            inputMode = ComplicationInputMode.CINE_SEQUENCE,
            vesselSegmentId = "LAD-7",
            confidence = 0.7,
            positiveVisualEvidence = true
        )
        assertTrue(duplicateResult is ComplicationCandidateAssemblyResult.Rejected)

        val missingSegment = SequenceComplicationCandidateAssembler.assembleSelectedFrames(
            selectedFrames = listOf(frames().first()),
            type = CoronaryComplicationType.DISSECTION,
            inputMode = ComplicationInputMode.STILL_IMAGE,
            vesselSegmentId = null,
            confidence = 0.7,
            positiveVisualEvidence = true
        )
        assertTrue(missingSegment is ComplicationCandidateAssemblyResult.Rejected)
    }
}
