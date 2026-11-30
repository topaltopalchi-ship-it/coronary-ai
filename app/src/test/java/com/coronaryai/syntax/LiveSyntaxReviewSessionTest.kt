package com.coronaryai.syntax

import org.junit.Assert.*
import org.junit.Test

class LiveSyntaxReviewSessionTest {
    @Test
    fun startsIncompleteAndNeverProducesNumericScore() {
        val session = LiveSyntaxReviewSession(listOf("segment-a", "segment-b"))
        val snapshot = session.snapshot()

        assertEquals(SyntaxReviewReadiness.INCOMPLETE, snapshot.readiness)
        assertEquals(listOf("segment-a", "segment-b"), snapshot.pendingSegmentIds)
        assertNull(snapshot.numericSyntaxScore)
        assertTrue(snapshot.researchOnly)
    }

    @Test
    fun updatesProgressAsSegmentsAreReviewed() {
        val session = LiveSyntaxReviewSession(listOf("segment-a", "segment-b"))

        val first = session.updateReview(
            "segment-a",
            SyntaxSegmentReviewStatus.REVIEWED,
            "Reviewed by operator"
        )
        assertEquals(1L, first.revision)
        assertEquals(listOf("segment-b"), first.pendingSegmentIds)
        assertEquals(SyntaxReviewReadiness.INCOMPLETE, first.readiness)

        val complete = session.updateReview(
            "segment-b",
            SyntaxSegmentReviewStatus.REVIEWED
        )
        assertEquals(2L, complete.revision)
        assertTrue(complete.pendingSegmentIds.isEmpty())
        assertEquals(
            SyntaxReviewReadiness.READY_FOR_SPECIALIST_REVIEW,
            complete.readiness
        )
        assertNull(complete.numericSyntaxScore)
    }

    @Test
    fun inadequateImageRemainsPending() {
        val session = LiveSyntaxReviewSession(listOf("segment-a"))
        val snapshot = session.updateReview(
            "segment-a",
            SyntaxSegmentReviewStatus.IMAGE_INADEQUATE
        )

        assertEquals(listOf("segment-a"), snapshot.pendingSegmentIds)
        assertEquals(SyntaxReviewReadiness.INCOMPLETE, snapshot.readiness)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsUnknownSegment() {
        LiveSyntaxReviewSession(listOf("segment-a"))
            .updateReview("not-in-catalogue", SyntaxSegmentReviewStatus.REVIEWED)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsDuplicateRequiredSegments() {
        LiveSyntaxReviewSession(listOf("segment-a", "segment-a"))
    }
}
