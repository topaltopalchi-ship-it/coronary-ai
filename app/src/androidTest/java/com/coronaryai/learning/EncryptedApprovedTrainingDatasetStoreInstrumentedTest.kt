package com.coronaryai.learning

import androidx.test.core.app.ApplicationProvider
import android.content.Context
import java.io.File
import java.security.MessageDigest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EncryptedApprovedTrainingDatasetStoreInstrumentedTest {
    private fun digest(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }

    private fun review(frameDigest: String, status: TeacherReviewStatus = TeacherReviewStatus.ACCEPTED) =
        TeacherReviewRecord(
            prediction = TeacherPrediction(
                candidateId = "candidate-test",
                task = CoronaryTeacherTask.VESSEL_SEGMENTATION,
                modelId = "research-teacher",
                modelVersion = "0.1",
                sourceFrameSha256 = frameDigest,
                sourceWidth = 64,
                sourceHeight = 48,
                confidence = 0.9,
                regions = listOf(
                    TeacherRegion("VESSEL_LUMEN", listOf(
                        NormalizedImagePoint(0.1, 0.2),
                        NormalizedImagePoint(0.8, 0.2),
                        NormalizedImagePoint(0.8, 0.7),
                        NormalizedImagePoint(0.1, 0.7)
                    ))
                ),
                createdAtEpochMillis = 1_800_000_000_000L
            ),
            status = status,
            reviewerId = "reviewer-internal-id",
            reviewerRole = ReviewerRole.QUALIFIED_CLINICIAN,
            reviewedAtEpochMillis = 1_800_000_000_100L,
            deidentified = true,
            researchUseAuthorized = true
        )

    @Test
    fun acceptedDeidentifiedAuthorizedFrameIsStoredEncryptedAndDuplicateIsRejected() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val bytes = ByteArray(4096) { (it % 239).toByte() }
        val frame = File(context.cacheDir, "dataset-admission-frame.bin")
        val frameDigest = digest(bytes)
        val root = File(context.noBackupFilesDir, "coronary_training_dataset")
        frame.writeBytes(bytes)
        try {
            val store = EncryptedApprovedTrainingDatasetStore(context)
            val result = store.admit(frame, review(frameDigest), frameDigest, 64, 48)
            assertTrue("Expected stored result, got $result", result is EncryptedApprovedTrainingDatasetStore.Result.Stored)

            val sample = File(root, frameDigest)
            assertTrue(File(sample, "frame.caim").isFile)
            assertTrue(File(sample, "manifest.caim").isFile)
            assertTrue(File(sample, "audit.caim").isFile)
            assertFalse(File(sample, "manifest.json.tmp").exists())
            assertFalse(File(sample, "audit.json.tmp").exists())
            assertFalse(File(sample, "manifest.caim").readBytes().toString(Charsets.UTF_8).contains("reviewer-internal-id"))

            val duplicate = store.admit(frame, review(frameDigest), frameDigest, 64, 48)
            assertTrue(duplicate is EncryptedApprovedTrainingDatasetStore.Result.Rejected)
            assertEquals(
                listOf("duplicate_frame"),
                (duplicate as EncryptedApprovedTrainingDatasetStore.Result.Rejected).reasons
            )
        } finally {
            frame.delete()
            File(root, frameDigest).deleteRecursively()
        }
    }

    @Test
    fun pendingOrUnauthorizedReviewCannotCreateDatasetFiles() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val bytes = ByteArray(2048) { (it % 193).toByte() }
        val frame = File(context.cacheDir, "dataset-admission-blocked.bin")
        val frameDigest = digest(bytes)
        val root = File(context.noBackupFilesDir, "coronary_training_dataset")
        frame.writeBytes(bytes)
        try {
            val store = EncryptedApprovedTrainingDatasetStore(context)
            val pending = store.admit(
                frame, review(frameDigest, TeacherReviewStatus.PENDING), frameDigest, 64, 48
            )
            assertTrue(pending is EncryptedApprovedTrainingDatasetStore.Result.Rejected)
            assertFalse(File(root, frameDigest).exists())

            val unauthorized = store.admit(
                frame,
                review(frameDigest).copy(researchUseAuthorized = false),
                frameDigest,
                64,
                48
            )
            assertTrue(unauthorized is EncryptedApprovedTrainingDatasetStore.Result.Rejected)
            assertFalse(File(root, frameDigest).exists())
        } finally {
            frame.delete()
            File(root, frameDigest).deleteRecursively()
        }
    }

    @Test
    fun sourceDigestMismatchCannotBeAdmitted() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val frame = File(context.cacheDir, "dataset-admission-digest-mismatch.bin")
        val bytes = ByteArray(1024) { (it % 157).toByte() }
        frame.writeBytes(bytes)
        val actualDigest = digest(bytes)
        val wrongDigest = "f".repeat(64)
        val root = File(context.noBackupFilesDir, "coronary_training_dataset")
        try {
            val result = EncryptedApprovedTrainingDatasetStore(context).admit(
                frame, review(actualDigest), wrongDigest, 64, 48
            )
            assertTrue(result is EncryptedApprovedTrainingDatasetStore.Result.Rejected)
            assertFalse(File(root, actualDigest).exists())
        } finally {
            frame.delete()
            File(root, actualDigest).deleteRecursively()
        }
    }
}
