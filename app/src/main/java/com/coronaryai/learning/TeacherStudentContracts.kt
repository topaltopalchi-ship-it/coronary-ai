package com.coronaryai.learning

/**
 * Typed boundary between a future coronary-specific online teacher and the
 * offline student-training dataset. This file contains contracts and gates only:
 * it does not upload images, call a network endpoint, or train a model.
 */
enum class CoronaryTeacherTask {
    VESSEL_SEGMENTATION,
    VESSEL_BRANCH_CLASSIFICATION,
    LESION_LOCALIZATION
}

enum class TeacherReviewStatus {
    PENDING,
    ACCEPTED,
    EDITED,
    REJECTED
}

enum class ReviewerRole {
    QUALIFIED_CLINICIAN,
    RESEARCH_ANNOTATOR,
    OTHER
}

/** Coordinates are normalized to the exact source frame, never millimetres. */
data class NormalizedImagePoint(val x: Double, val y: Double) {
    fun isInsideFrame(): Boolean =
        x.isFinite() && y.isFinite() && x in 0.0..1.0 && y in 0.0..1.0
}

enum class TeacherRegionGeometry {
    POLYLINE,
    POLYGON
}

data class TeacherRegion(
    val label: String,
    val points: List<NormalizedImagePoint>,
    val geometry: TeacherRegionGeometry = TeacherRegionGeometry.POLYGON
)

data class TeacherPrediction(
    val candidateId: String,
    val task: CoronaryTeacherTask,
    val modelId: String,
    val modelVersion: String,
    val sourceFrameSha256: String,
    val sourceWidth: Int,
    val sourceHeight: Int,
    val confidence: Double,
    val regions: List<TeacherRegion>,
    val createdAtEpochMillis: Long
) {
    fun validationErrors(expectedFrameSha256: String, expectedWidth: Int, expectedHeight: Int): List<String> {
        val errors = mutableListOf<String>()
        if (candidateId.isBlank()) errors += "candidate_id_missing"
        if (modelId.isBlank()) errors += "model_id_missing"
        if (modelVersion.isBlank()) errors += "model_version_missing"
        if (!sourceFrameSha256.matches(Regex("^[a-fA-F0-9]{64}$"))) errors += "invalid_frame_digest"
        if (sourceFrameSha256 != expectedFrameSha256) errors += "frame_digest_mismatch"
        if (sourceWidth <= 0 || sourceHeight <= 0) errors += "invalid_source_dimensions"
        if (sourceWidth != expectedWidth || sourceHeight != expectedHeight) errors += "source_dimensions_mismatch"
        if (!confidence.isFinite() || confidence !in 0.0..1.0) errors += "invalid_confidence"
        if (createdAtEpochMillis <= 0L) errors += "invalid_prediction_timestamp"
        if (regions.isEmpty()) errors += "empty_prediction_regions"
        regions.forEachIndexed { index, region ->
            if (region.label.isBlank()) errors += "region_${index}_missing_label"
            if (task == CoronaryTeacherTask.VESSEL_SEGMENTATION &&
                region.label !in setOf("VESSEL_LUMEN", "LESION_REGION")
            ) errors += "region_${index}_unknown_segmentation_label"
            val minimumPoints = if (region.geometry == TeacherRegionGeometry.POLYGON) 3 else 2
            if (region.points.size < minimumPoints) errors += "region_${index}_insufficient_points"
            if (task == CoronaryTeacherTask.VESSEL_SEGMENTATION &&
                region.geometry != TeacherRegionGeometry.POLYGON
            ) errors += "region_${index}_segmentation_requires_polygon"
            if (region.points.any { !it.isInsideFrame() }) errors += "region_${index}_coordinate_out_of_bounds"
        }
        return errors
    }
}

data class TeacherReviewRecord(
    val prediction: TeacherPrediction,
    val status: TeacherReviewStatus,
    val reviewerId: String?,
    val reviewerRole: ReviewerRole?,
    val reviewedAtEpochMillis: Long?,
    val deidentified: Boolean,
    val researchUseAuthorized: Boolean,
    val correctedPrediction: TeacherPrediction? = null
)

data class TrainingEligibility(val eligible: Boolean, val reasons: List<String>)

/**
 * Conservative gate: only a qualified-clinician accepted/corrected annotation
 * from a de-identified, research-authorized frame may enter a training dataset.
 */
object TeacherTrainingEligibility {
    fun evaluate(
        review: TeacherReviewRecord,
        expectedFrameSha256: String,
        expectedWidth: Int,
        expectedHeight: Int
    ): TrainingEligibility {
        val reasons = mutableListOf<String>()
        val reviewedPrediction = review.correctedPrediction ?: review.prediction

        if (review.status != TeacherReviewStatus.ACCEPTED &&
            review.status != TeacherReviewStatus.EDITED
        ) reasons += "review_not_accepted"
        if (review.reviewerId.isNullOrBlank()) reasons += "reviewer_identity_missing"
        if (review.reviewerRole != ReviewerRole.QUALIFIED_CLINICIAN) {
            reasons += "qualified_clinician_review_required"
        }
        if (review.reviewedAtEpochMillis == null || review.reviewedAtEpochMillis <= 0L) {
            reasons += "review_timestamp_missing"
        }
        if (!review.deidentified) reasons += "deidentification_not_confirmed"
        if (!review.researchUseAuthorized) reasons += "research_use_not_authorized"

        reasons += reviewedPrediction.validationErrors(
            expectedFrameSha256 = expectedFrameSha256,
            expectedWidth = expectedWidth,
            expectedHeight = expectedHeight
        )

        if (review.status == TeacherReviewStatus.EDITED && review.correctedPrediction == null) {
            reasons += "edited_review_requires_corrected_prediction"
        }
        if (review.status == TeacherReviewStatus.ACCEPTED && review.correctedPrediction != null) {
            reasons += "accepted_review_must_not_include_correction"
        }
        review.correctedPrediction?.let { corrected ->
            val original = review.prediction
            if (corrected.candidateId != original.candidateId ||
                corrected.task != original.task ||
                corrected.modelId != original.modelId ||
                corrected.modelVersion != original.modelVersion ||
                corrected.sourceFrameSha256 != original.sourceFrameSha256 ||
                corrected.sourceWidth != original.sourceWidth ||
                corrected.sourceHeight != original.sourceHeight
            ) reasons += "correction_provenance_mismatch"
        }

        return TrainingEligibility(reasons.isEmpty(), reasons.distinct())
    }
}
