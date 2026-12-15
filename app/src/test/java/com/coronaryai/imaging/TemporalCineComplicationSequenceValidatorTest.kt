package com.coronaryai.imaging

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TemporalCineComplicationSequenceValidatorTest {

    private fun frame(
        index: Long,
        source: String = "cine-source-1",
        view: String = "LAO-CRA",
        timestamp: Long? = index * 40L,
        phase: TemporalCardiacPhase = TemporalCardiacPhase.UNKNOWN,
        phaseSource: CardiacPhaseEvidenceSource = CardiacPhaseEvidenceSource.NONE
    ) = TemporalCineFrameMetadata(
        sourceId = source,
        frameIndex = index,
        timestampMillis = timestamp,
        viewIdentifier = view,
        primaryAngleDegrees = 30.0,
        secondaryAngleDegrees = 15.0,
        cardiacPhase = phase,
        phaseEvidenceSource = phaseSource
    )

    @Test
    fun acceptsDissectionSequenceAndSortsByFrameIndex() {
        val result = TemporalCineComplicationSequenceValidator.validate(
            TemporalCineSequenceEvidence(
                task = TemporalCineComplicationTask.DISSECTION,
                frames = listOf(frame(2), frame(0), frame(1))
            )
        )

        assertEquals(TemporalCineSequenceStatus.ELIGIBLE_FOR_RESEARCH_INFERENCE, result.status)
        assertEquals(listOf(0L, 1L, 2L), result.orderedFrames.map { it.frameIndex })
        assertTrue(result.researchOnly)
        assertEquals(false, result.clinicalDiagnosisEstablished)
    }

    @Test
    fun rejectsMixedSourceFrames() {
        val result = TemporalCineComplicationSequenceValidator.validate(
            TemporalCineSequenceEvidence(
                task = TemporalCineComplicationTask.DISSECTION,
                frames = listOf(frame(0), frame(1, source = "different-source"))
            )
        )

        assertEquals(TemporalCineSequenceStatus.INVALID_SEQUENCE, result.status)
        assertTrue(result.issues.any { it.contains("mix source") })
    }

    @Test
    fun rejectsDifferentViewsInsideOneTemporalSequence() {
        val result = TemporalCineComplicationSequenceValidator.validate(
            TemporalCineSequenceEvidence(
                task = TemporalCineComplicationTask.DISSECTION,
                frames = listOf(frame(0), frame(1, view = "RAO-CAU"))
            )
        )

        assertEquals(TemporalCineSequenceStatus.INVALID_SEQUENCE, result.status)
        assertTrue(result.issues.any { it.contains("separate temporal sequences") })
    }

    @Test
    fun rejectsDuplicateAndNonMonotonicTimestamps() {
        val duplicate = TemporalCineComplicationSequenceValidator.validate(
            TemporalCineSequenceEvidence(
                task = TemporalCineComplicationTask.DISSECTION,
                frames = listOf(frame(0, timestamp = 0L), frame(1, timestamp = 0L))
            )
        )
        assertEquals(TemporalCineSequenceStatus.INVALID_SEQUENCE, duplicate.status)

        val reversed = TemporalCineComplicationSequenceValidator.validate(
            TemporalCineSequenceEvidence(
                task = TemporalCineComplicationTask.DISSECTION,
                frames = listOf(frame(0, timestamp = 80L), frame(1, timestamp = 40L))
            )
        )
        assertEquals(TemporalCineSequenceStatus.INVALID_SEQUENCE, reversed.status)
    }

    @Test
    fun perforationRequiresExplicitExtravascularEvidence() {
        val missingEvidence = TemporalCineComplicationSequenceValidator.validate(
            TemporalCineSequenceEvidence(
                task = TemporalCineComplicationTask.PERFORATION,
                frames = listOf(frame(0), frame(1))
            )
        )
        assertEquals(TemporalCineSequenceStatus.INSUFFICIENT_EVIDENCE, missingEvidence.status)

        val accepted = TemporalCineComplicationSequenceValidator.validate(
            TemporalCineSequenceEvidence(
                task = TemporalCineComplicationTask.PERFORATION,
                frames = listOf(frame(0), frame(1)),
                extravascularContrastEvidenceFrameIndices = setOf(1L)
            )
        )
        assertEquals(TemporalCineSequenceStatus.ELIGIBLE_FOR_RESEARCH_INFERENCE, accepted.status)
    }

    @Test
    fun myocardialBridgeRequiresVerifiedPhaseAndBothTemporalFindings() {
        val unverified = TemporalCineComplicationSequenceValidator.validate(
            TemporalCineSequenceEvidence(
                task = TemporalCineComplicationTask.MYOCARDIAL_BRIDGE,
                frames = listOf(frame(0), frame(1)),
                systolicCompressionEvidence = true,
                diastolicReleaseEvidence = true
            )
        )
        assertEquals(TemporalCineSequenceStatus.INSUFFICIENT_EVIDENCE, unverified.status)

        val verified = TemporalCineComplicationSequenceValidator.validate(
            TemporalCineSequenceEvidence(
                task = TemporalCineComplicationTask.MYOCARDIAL_BRIDGE,
                frames = listOf(
                    frame(
                        0,
                        phase = TemporalCardiacPhase.SYSTOLE,
                        phaseSource = CardiacPhaseEvidenceSource.SPECIALIST_ANNOTATION
                    ),
                    frame(
                        1,
                        phase = TemporalCardiacPhase.DIASTOLE,
                        phaseSource = CardiacPhaseEvidenceSource.ACQUISITION_METADATA
                    )
                ),
                systolicCompressionEvidence = true,
                diastolicReleaseEvidence = true
            )
        )
        assertEquals(TemporalCineSequenceStatus.ELIGIBLE_FOR_RESEARCH_INFERENCE, verified.status)
    }

    @Test
    fun rejectsPhaseWithoutEvidenceSourceAndEvidenceForUnknownPhase() {
        val knownWithoutSource = TemporalCineComplicationSequenceValidator.validate(
            TemporalCineSequenceEvidence(
                task = TemporalCineComplicationTask.DISSECTION,
                frames = listOf(
                    frame(0, phase = TemporalCardiacPhase.SYSTOLE),
                    frame(1)
                )
            )
        )
        assertEquals(TemporalCineSequenceStatus.INVALID_SEQUENCE, knownWithoutSource.status)

        val unknownWithSource = TemporalCineComplicationSequenceValidator.validate(
            TemporalCineSequenceEvidence(
                task = TemporalCineComplicationTask.DISSECTION,
                frames = listOf(
                    frame(
                        0,
                        phase = TemporalCardiacPhase.UNKNOWN,
                        phaseSource = CardiacPhaseEvidenceSource.SPECIALIST_ANNOTATION
                    ),
                    frame(1)
                )
            )
        )
        assertEquals(TemporalCineSequenceStatus.INVALID_SEQUENCE, unknownWithSource.status)
    }

    @Test
    fun rejectsLeakageEvidenceThatReferencesUnknownFrame() {
        val result = TemporalCineComplicationSequenceValidator.validate(
            TemporalCineSequenceEvidence(
                task = TemporalCineComplicationTask.PERFORATION,
                frames = listOf(frame(0), frame(1)),
                extravascularContrastEvidenceFrameIndices = setOf(99L)
            )
        )
        assertEquals(TemporalCineSequenceStatus.INVALID_SEQUENCE, result.status)
    }
}
