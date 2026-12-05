package com.coronaryai.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ResearchReportDraftFactoryTest {
    @Test
    fun generatedDraftContainsTechnicalStatusButNoClinicalFindingsOrActions() {
        val draft = ResearchReportDraftFactory.create(
            caseCode = "LOCAL-TEST-1",
            createdAt = "2026-11-30",
            sequenceStatus = "COMPLETED",
            qualityGateStatus = "SOME_FRAMES_EXCLUDED",
            analyzedFrameCount = 8,
            excludedFrameCount = 2,
            modelIdentifier = "research-model-v1"
        )

        assertTrue(draft.clinicalSummary.contains("COMPLETED"))
        assertTrue(draft.clinicalSummary.contains("8"))
        assertTrue(draft.clinicalSummary.contains("research-model-v1"))
        assertTrue(draft.clinicalSummary.contains("No coronary anatomy"))
        assertTrue(draft.vesselFindings.isEmpty())
        assertTrue(draft.procedureActions.isEmpty())
        assertTrue(draft.unresolvedItems.any { it.contains("Clinical interpretation is disabled") })
        assertTrue(draft.toPlainText().contains("DRAFT ONLY"))
    }

    @Test
    fun missingModelIdentifierIsReportedWithoutInventingOne() {
        val draft = ResearchReportDraftFactory.create(
            caseCode = "LOCAL-TEST-2",
            createdAt = "2026-11-30",
            sequenceStatus = "NOT_RUN",
            qualityGateStatus = "NO_USABLE_FRAMES",
            analyzedFrameCount = 0,
            excludedFrameCount = 5
        )

        assertTrue(draft.clinicalSummary.contains("Model: not identified"))
        assertEquals(emptyList<String>(), draft.vesselFindings)
        assertEquals(emptyList<String>(), draft.procedureActions)
    }

    @Test
    fun invalidCountsAreRejected() {
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            ResearchReportDraftFactory.create(
                caseCode = "LOCAL-TEST-3",
                createdAt = "2026-11-30",
                sequenceStatus = "FAILED",
                qualityGateStatus = "NO_USABLE_FRAMES",
                analyzedFrameCount = -1,
                excludedFrameCount = 0
            )
        }
    }
}
