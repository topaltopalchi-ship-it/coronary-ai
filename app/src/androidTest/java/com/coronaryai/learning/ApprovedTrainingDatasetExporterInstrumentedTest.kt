package com.coronaryai.learning

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.test.core.app.ApplicationProvider
import com.coronaryai.media.EncryptedMediaStore
import java.io.File
import java.security.MessageDigest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ApprovedTrainingDatasetExporterInstrumentedTest {
    private fun digest(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(4096)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun addApprovedSample(context: Context, index: Int, patientToken: String): String {
        val root = File(context.noBackupFilesDir, "coronary_training_dataset")
        check(root.mkdirs() || root.isDirectory)
        val frame = File(context.cacheDir, "export-frame-$index.png")
        val bitmap = Bitmap.createBitmap(12, 10, Bitmap.Config.ARGB_8888)
        for (y in 0 until 10) for (x in 0 until 12) {
            val value = (x * 9 + y * 7 + index * 23) and 0xff
            bitmap.setPixel(x, y, (0xff shl 24) or (value shl 16) or (value shl 8) or value)
        }
        frame.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        bitmap.recycle()
        val sampleId = digest(frame)
        val sampleDir = File(root, sampleId)
        check(sampleDir.mkdir())
        val mask = File(context.cacheDir, "export-mask-$index.raw")
        mask.writeBytes(ByteArray(120) { if (it % 5 == 0) 2 else 1 })
        val manifest = JSONObject()
            .put("schemaVersion", 1)
            .put("sampleId", sampleId)
            .put("patientGroupToken", patientToken)
            .put("frameSha256", sampleId)
            .put("sourceWidth", 12)
            .put("sourceHeight", 10)
            .put("maskEncoding", "UINT8_RAW")
            .put("task", "VESSEL_SEGMENTATION")
            .put("reviewStatus", "ACCEPTED")
            .put("reviewerId", "reviewer-test")
            .put("deidentifiedAttested", true)
            .put("researchUseAuthorized", true)
            .put("researchOnly", true)
        val manifestFile = File(context.cacheDir, "export-manifest-$index.json")
        manifestFile.writeText(manifest.toString())
        val auditFile = File(context.cacheDir, "export-audit-$index.json")
        auditFile.writeText(
            JSONObject()
                .put("event", "approved_sample_admitted")
                .put("sampleId", sampleId)
                .put("reviewStatus", "ACCEPTED")
                .put("reviewerId", "reviewer-test")
                .toString()
        )
        try {
            EncryptedMediaStore.encrypt(frame, File(sampleDir, "frame.caim"))
            EncryptedMediaStore.encrypt(mask, File(sampleDir, "mask.u8.caim"))
            EncryptedMediaStore.encrypt(manifestFile, File(sampleDir, "manifest.caim"))
            EncryptedMediaStore.encrypt(auditFile, File(sampleDir, "audit.caim"))
        } finally {
            frame.delete()
            mask.delete()
            manifestFile.delete()
            auditFile.delete()
        }
        return sampleId
    }

    @Test
    fun exportsThreePatientsToPngAndLeakageSafeCsvWithUnreviewedDecisions() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val datasetRoot = File(context.noBackupFilesDir, "coronary_training_dataset")
        val destination = File(context.noBackupFilesDir, "coronary_training_export_test")
        val patientTokens = listOf(
            "patient-group-token-A001",
            "patient-group-token-B002",
            "patient-group-token-C003"
        )
        try {
            patientTokens.forEachIndexed { index, token -> addApprovedSample(context, index, token) }
            val result = ApprovedTrainingDatasetExporter(context).export(destination)
            assertTrue("Unexpected export result: $result", result is ApprovedTrainingDatasetExporter.Result.Exported)
            val exported = result as ApprovedTrainingDatasetExporter.Result.Exported
            assertEquals(3, exported.sampleCount)
            assertEquals(3, exported.patientCount)

            val rows = File(destination, "manifest.csv").readLines().drop(1)
            assertEquals(3, rows.size)
            val splitsByPatient = rows.associate { line ->
                val columns = line.split(",").map { it.trim('"') }
                columns[1] to columns[0]
            }
            assertEquals(3, splitsByPatient.values.distinct().size)
            assertTrue(splitsByPatient.values.containsAll(listOf("train", "val", "test")))

            val reviewLines = File(destination, "mask-review.csv").readLines()
            assertEquals(4, reviewLines.size)
            assertTrue(reviewLines.drop(1).all { it.endsWith("\"unreviewed\"") })

            val maskFile = destination.walkTopDown().first { it.isFile && it.parentFile.name == "masks" }
            val maskBytes = maskFile.readBytes()
            assertEquals(0, maskBytes[25].toInt()) // PNG grayscale color type
            assertEquals(8, maskBytes[24].toInt()) // 8-bit depth
            assertTrue(BitmapFactory.decodeFile(maskFile.absolutePath) != null)
            assertTrue(File(destination, "EXPORT_README.txt").isFile)
        } finally {
            destination.deleteRecursively()
            datasetRoot.deleteRecursively()
            File(context.noBackupFilesDir, ".coronary-export-tmp").deleteRecursively()
        }
    }

    @Test
    fun refusesToExportToSharedOrExternalStorage() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val external = File(context.cacheDir, "not-app-private-export")
        val result = ApprovedTrainingDatasetExporter(context).export(external)
        assertTrue(result is ApprovedTrainingDatasetExporter.Result.Rejected)
        assertFalse(external.exists())
    }
}
