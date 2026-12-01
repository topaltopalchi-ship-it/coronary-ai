package com.coronaryai.learning

import androidx.test.core.app.ApplicationProvider
import android.graphics.Bitmap
import android.content.Context
import com.coronaryai.media.EncryptedMediaStore
import java.io.File
import java.security.MessageDigest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.json.JSONObject
import org.junit.Test

class EncryptedApprovedTrainingDatasetStoreInstrumentedTest {
    private fun createFrame(context: Context, name: String): File {
        val bitmap = Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888)
        for (y in 0 until 48) {
            for (x in 0 until 64) {
                val value = (x * 3 + y * 5) and 0xff
                bitmap.setPixel(x, y, (0xff shl 24) or (value shl 16) or (value shl 8) or value)
            }
        }
        val file = File(context.cacheDir, name)
        file.outputStream().use { output ->
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
        }
        bitmap.recycle()
        return file
    }

    private fun digest(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(8192)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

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
        val frame = createFrame(context, "dataset-admission-frame.png")
        val frameDigest = digest(frame)
        val root = File(context.noBackupFilesDir, "coronary_training_dataset")
        val rawMask = File(context.cacheDir, "dataset-admission-mask.raw")
        val manifestPlain = File(context.cacheDir, "dataset-admission-manifest.json")
        try {
            val store = EncryptedApprovedTrainingDatasetStore(context)
            val result = store.admit(frame, review(frameDigest), frameDigest, 64, 48, "patient-group-token-0001")
            assertTrue("Expected stored result, got $result", result is EncryptedApprovedTrainingDatasetStore.Result.Stored)

            val sample = File(root, frameDigest)
            assertTrue(File(sample, "frame.caim").isFile)
            assertTrue(File(sample, "mask.u8.caim").isFile)
            assertTrue(File(sample, "manifest.caim").isFile)
            assertTrue(File(sample, "audit.caim").isFile)
            EncryptedMediaStore.decryptToFile(File(sample, "mask.u8.caim"), rawMask)
            assertEquals(64 * 48, rawMask.length().toInt())
            assertTrue(rawMask.readBytes().any { it.toInt() == 1 })
            EncryptedMediaStore.decryptToFile(File(sample, "manifest.caim"), manifestPlain)
            assertEquals(
                "patient-group-token-0001",
                JSONObject(manifestPlain.readText()).getString("patientGroupToken")
            )
            assertFalse(File(sample, "manifest.json.tmp").exists())
            assertFalse(File(sample, "audit.json.tmp").exists())
            assertFalse(File(sample, "manifest.caim").readBytes().toString(Charsets.UTF_8).contains("reviewer-internal-id"))

            val duplicate = store.admit(
                frame, review(frameDigest), frameDigest, 64, 48, "patient-group-token-0001"
            )
            assertTrue(duplicate is EncryptedApprovedTrainingDatasetStore.Result.Rejected)
            assertEquals(
                listOf("duplicate_frame"),
                (duplicate as EncryptedApprovedTrainingDatasetStore.Result.Rejected).reasons
            )
        } finally {
            frame.delete()
            rawMask.delete()
            manifestPlain.delete()
            File(root, frameDigest).deleteRecursively()
        }
    }

    @Test
    fun pendingOrUnauthorizedReviewCannotCreateDatasetFiles() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val frame = createFrame(context, "dataset-admission-blocked.png")
        val frameDigest = digest(frame)
        val root = File(context.noBackupFilesDir, "coronary_training_dataset")
        try {
            val store = EncryptedApprovedTrainingDatasetStore(context)
            val pending = store.admit(
                frame, review(frameDigest, TeacherReviewStatus.PENDING), frameDigest, 64, 48, "patient-group-token-0001"
            )
            assertTrue(pending is EncryptedApprovedTrainingDatasetStore.Result.Rejected)
            assertFalse(File(root, frameDigest).exists())

            val unauthorized = store.admit(
                frame,
                review(frameDigest).copy(researchUseAuthorized = false),
                frameDigest,
                64,
                48,
                "patient-group-token-0001"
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
        val frame = createFrame(context, "dataset-admission-digest-mismatch.png")
        val actualDigest = digest(frame)
        val root = File(context.noBackupFilesDir, "coronary_training_dataset")
        try {
            frame.appendBytes(byteArrayOf(0x41, 0x42, 0x43))
            val result = EncryptedApprovedTrainingDatasetStore(context).admit(
                frame, review(actualDigest), actualDigest, 64, 48, "patient-group-token-0001"
            )
            assertTrue(result is EncryptedApprovedTrainingDatasetStore.Result.Rejected)
            assertEquals(
                listOf("source_frame_digest_mismatch"),
                (result as EncryptedApprovedTrainingDatasetStore.Result.Rejected).reasons
            )
            assertFalse(File(root, actualDigest).exists())
        } finally {
            frame.delete()
            File(root, actualDigest).deleteRecursively()
        }
    }
    @Test
    fun invalidPatientGroupingTokenCannotBeStored() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val frame = createFrame(context, "dataset-admission-invalid-group.png")
        val frameDigest = digest(frame)
        val root = File(context.noBackupFilesDir, "coronary_training_dataset")
        try {
            val result = EncryptedApprovedTrainingDatasetStore(context).admit(
                frame, review(frameDigest), frameDigest, 64, 48, "patient-123"
            )
            assertTrue(result is EncryptedApprovedTrainingDatasetStore.Result.Rejected)
            assertEquals(
                listOf("invalid_patient_group_token"),
                (result as EncryptedApprovedTrainingDatasetStore.Result.Rejected).reasons
            )
            assertFalse(File(root, frameDigest).exists())
        } finally {
            frame.delete()
            File(root, frameDigest).deleteRecursively()
        }
    }

}
