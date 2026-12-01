package com.coronaryai.learning

import android.content.Context
import android.graphics.BitmapFactory
import com.coronaryai.media.EncryptedMediaStore
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

/**
 * App-private, encrypted admission store for research-only training samples.
 *
 * The caller must only provide a frame after institutional authorization and
 * de-identification review. This class checks the attestation flags and exact
 * frame digest, but it cannot detect burned-in identifiers in image pixels.
 * No patient identifiers or original filenames are written to the manifest.
 */
class EncryptedApprovedTrainingDatasetStore(context: Context) {
    private val root = File(context.noBackupFilesDir, "coronary_training_dataset")

    sealed class Result {
        data class Stored(val sampleId: String) : Result()
        data class Rejected(val reasons: List<String>) : Result()
        data class Failed(val reason: String) : Result()
    }

    fun admit(
        sourceFrame: File,
        review: TeacherReviewRecord,
        expectedFrameSha256: String,
        expectedWidth: Int,
        expectedHeight: Int,
        patientGroupToken: String
    ): Result = synchronized(ADMISSION_LOCK) {
        admitLocked(sourceFrame, review, expectedFrameSha256, expectedWidth, expectedHeight, patientGroupToken)
    }

    private fun admitLocked(
        sourceFrame: File,
        review: TeacherReviewRecord,
        expectedFrameSha256: String,
        expectedWidth: Int,
        expectedHeight: Int,
        patientGroupToken: String
    ): Result {
        if (!patientGroupToken.matches(Regex("^[A-Za-z0-9_-]{16,64}$"))) {
            return Result.Rejected(listOf("invalid_patient_group_token"))
        }
        val eligibility = TeacherTrainingEligibility.evaluate(
            review, expectedFrameSha256, expectedWidth, expectedHeight
        )
        if (!eligibility.eligible) return Result.Rejected(eligibility.reasons)
        if ((review.correctedPrediction ?: review.prediction).task != CoronaryTeacherTask.VESSEL_SEGMENTATION) {
            return Result.Rejected(listOf("unsupported_training_task"))
        }
        if (!sourceFrame.isFile || sourceFrame.length() <= 0L) {
            return Result.Rejected(listOf("source_frame_unavailable"))
        }
        if (!expectedFrameSha256.matches(Regex("^[a-fA-F0-9]{64}$"))) {
            return Result.Rejected(listOf("invalid_expected_frame_digest"))
        }

        return try {
            val actualDigest = sha256(sourceFrame)
            if (!actualDigest.equals(expectedFrameSha256, ignoreCase = true)) {
                return Result.Rejected(listOf("source_frame_digest_mismatch"))
            }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(sourceFrame.absolutePath, bounds)
            if (bounds.outWidth != expectedWidth || bounds.outHeight != expectedHeight) {
                return Result.Rejected(listOf("source_image_dimensions_mismatch"))
            }
            val reviewed = review.correctedPrediction ?: review.prediction
            val rasterizedMask = when (
                val result = TeacherPolygonMaskRasterizer.rasterize(expectedWidth, expectedHeight, reviewed.regions)
            ) {
                is TeacherPolygonMaskRasterizer.Result.Success -> result.pixels
                is TeacherPolygonMaskRasterizer.Result.Rejected -> return Result.Rejected(listOf(result.reason))
            }
            if (!root.exists() && !root.mkdirs()) {
                return Result.Failed("dataset_directory_unavailable")
            }

            // A frame digest is the stable duplicate key; source names never enter storage.
            val sampleId = actualDigest.lowercase()
            val destination = File(root, sampleId)
            if (destination.exists()) return Result.Rejected(listOf("duplicate_frame"))

            val staging = File(root, ".pending-${UUID.randomUUID()}")
            if (!staging.mkdir()) return Result.Failed("staging_directory_unavailable")
            try {
                EncryptedMediaStore.encrypt(sourceFrame, File(staging, "frame.caim"))
                val maskPlain = File(staging, "mask.u8.tmp")
                maskPlain.writeBytes(rasterizedMask)
                rasterizedMask.fill(0)
                try {
                    EncryptedMediaStore.encrypt(maskPlain, File(staging, "mask.u8.caim"))
                } finally {
                    maskPlain.delete()
                }

                val reviewerId = review.reviewerId
                    ?: throw IllegalStateException("Eligible review is missing its reviewer identity.")
                val manifest = buildManifest(
                    sampleId = sampleId,
                    review = review,
                    reviewed = reviewed,
                    reviewerId = reviewerId,
                    patientGroupToken = patientGroupToken
                )
                val manifestPlain = File(staging, "manifest.json.tmp")
                manifestPlain.writeText(manifest.toString(), Charsets.UTF_8)
                try {
                    EncryptedMediaStore.encrypt(manifestPlain, File(staging, "manifest.caim"))
                } finally {
                    manifestPlain.delete()
                }

                val audit = JSONObject()
                    .put("event", "approved_sample_admitted")
                    .put("sampleId", sampleId)
                    .put("reviewStatus", review.status.name)
                    .put("reviewerId", reviewerId)
                    .put("reviewedAtEpochMillis", review.reviewedAtEpochMillis!!)
                    .put("recordedAtEpochMillis", System.currentTimeMillis())
                    .put("researchOnly", true)
                val auditPlain = File(staging, "audit.json.tmp")
                auditPlain.writeText(audit.toString(), Charsets.UTF_8)
                try {
                    EncryptedMediaStore.encrypt(auditPlain, File(staging, "audit.caim"))
                } finally {
                    auditPlain.delete()
                }

                if (!staging.renameTo(destination)) {
                    throw IOException("Could not atomically publish the encrypted sample.")
                }
                Result.Stored(sampleId)
            } catch (error: Exception) {
                staging.deleteRecursively()
                Result.Failed(error.message ?: "encrypted_sample_write_failed")
            }
        } catch (error: Exception) {
            Result.Failed(error.message ?: "sample_admission_failed")
        }
    }

    private fun buildManifest(
        sampleId: String,
        review: TeacherReviewRecord,
        reviewed: TeacherPrediction,
        reviewerId: String,
        patientGroupToken: String
    ): JSONObject {
        val regions = JSONArray()
        reviewed.regions.forEach { region ->
            val points = JSONArray()
            region.points.forEach { point ->
                points.put(JSONObject().put("x", point.x).put("y", point.y))
            }
            regions.put(JSONObject().put("label", region.label).put("geometry", region.geometry.name).put("points", points))
        }
        return JSONObject()
            .put("schemaVersion", 1)
            .put("sampleId", sampleId)
            .put("patientGroupToken", patientGroupToken)
            .put("frameSha256", reviewed.sourceFrameSha256.lowercase())
            .put("sourceWidth", reviewed.sourceWidth)
            .put("sourceHeight", reviewed.sourceHeight)
            .put("maskEncoding", "UINT8_RAW")
            .put("maskValues", JSONObject().put("0", "BACKGROUND").put("1", "VESSEL_LUMEN").put("2", "LESION_REGION"))
            .put("task", reviewed.task.name)
            .put("teacherModelId", reviewed.modelId)
            .put("teacherModelVersion", reviewed.modelVersion)
            .put("reviewStatus", review.status.name)
            .put("reviewerId", reviewerId)
            .put("reviewedAtEpochMillis", review.reviewedAtEpochMillis!!)
            .put("deidentifiedAttested", true)
            .put("researchUseAuthorized", true)
            .put("regions", regions)
            .put("researchOnly", true)
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
            buffer.fill(0)
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        private val ADMISSION_LOCK = Any()
    }
}
