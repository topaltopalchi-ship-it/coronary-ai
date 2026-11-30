package com.coronaryai.syntax

/**
 * Research-stage review state for a future live SYNTAX Score I workflow.
 *
 * This class tracks whether required coronary segments have been reviewed.
 * It intentionally does NOT calculate, estimate, or expose a numeric SYNTAX score.
 * The required segment catalogue must come from a separately validated SYNTAX I
 * implementation; callers must not invent or silently omit required segments.
 */
enum class SyntaxSegmentReviewStatus {
    NOT_REVIEWED,
    IMAGE_INADEQUATE,
    REVIEWED
}

enum class SyntaxReviewReadiness {
    INCOMPLETE,
    READY_FOR_SPECIALIST_REVIEW
}

data class SyntaxSegmentReview(
    val segmentId: String,
    val status: SyntaxSegmentReviewStatus,
    val reviewerNote: String? = null
) {
    init {
        require(segmentId.isNotBlank()) { "segmentId must not be blank" }
        require(reviewerNote == null || reviewerNote.length <= 2_000) {
            "reviewerNote is too long"
        }
    }
}

data class LiveSyntaxReviewSnapshot internal constructor(
    val revision: Long,
    val requiredSegmentIds: List<String>,
    val reviews: Map<String, SyntaxSegmentReview>,
    val pendingSegmentIds: List<String>,
    val readiness: SyntaxReviewReadiness
) {
    /** Numeric scoring is deliberately unavailable until a validated scorer exists. */
    val numericSyntaxScore: Int? get() = null

    /** This workflow is research-only and cannot support clinical interpretation. */
    val researchOnly: Boolean get() = true
}

/**
 * Thread-safe, in-memory progress tracker for a live angiography review.
 * It is a workflow primitive, not an anatomical detector or scoring algorithm.
 */
class LiveSyntaxReviewSession(requiredSegmentIds: List<String>) {
    private val required = requiredSegmentIds.map { it.trim() }
    private val reviews = linkedMapOf<String, SyntaxSegmentReview>()
    private var revision = 0L

    init {
        require(required.isNotEmpty()) { "At least one required segment is needed" }
        require(required.all { it.isNotBlank() }) { "Segment IDs must not be blank" }
        require(required.distinct().size == required.size) { "Segment IDs must be unique" }
        required.forEach { id ->
            reviews[id] = SyntaxSegmentReview(id, SyntaxSegmentReviewStatus.NOT_REVIEWED)
        }
    }

    @Synchronized
    fun updateReview(
        segmentId: String,
        status: SyntaxSegmentReviewStatus,
        reviewerNote: String? = null
    ): LiveSyntaxReviewSnapshot {
        require(segmentId in reviews) { "Unknown segment: $segmentId" }
        reviews[segmentId] = SyntaxSegmentReview(segmentId, status, reviewerNote)
        revision += 1
        return snapshotLocked()
    }

    @Synchronized
    fun snapshot(): LiveSyntaxReviewSnapshot = snapshotLocked()

    private fun snapshotLocked(): LiveSyntaxReviewSnapshot {
        val copiedReviews = reviews.toMap()
        val pending = required.filter {
            copiedReviews.getValue(it).status != SyntaxSegmentReviewStatus.REVIEWED
        }
        return LiveSyntaxReviewSnapshot(
            revision = revision,
            requiredSegmentIds = required.toList(),
            reviews = copiedReviews,
            pendingSegmentIds = pending,
            readiness = if (pending.isEmpty()) {
                SyntaxReviewReadiness.READY_FOR_SPECIALIST_REVIEW
            } else {
                SyntaxReviewReadiness.INCOMPLETE
            }
        )
    }
}
