package com.coronaryai.learning

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.coronaryai.media.EncryptedMediaStore
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.zip.CRC32
import java.util.zip.DeflaterOutputStream
import org.json.JSONObject

/**
 * Explicit, local-only export of clinician-approved encrypted samples into the
 * PNG/CSV layout consumed by training/train_coronary_unet.py.
 *
 * The destination must be inside app-private noBackupFilesDir. Exported files
 * are plaintext inside that private directory; callers must make this an
 * explicit user action and remove the export when it is no longer needed.
 */
class ApprovedTrainingDatasetExporter(context: Context) {
    private val appRoot = context.noBackupFilesDir.canonicalFile
    private val sourceRoot = File(appRoot, "coronary_training_dataset")

    sealed class Result {
        data class Exported(val directory: File, val sampleCount: Int, val patientCount: Int) : Result()
        data class Rejected(val reason: String) : Result()
        data class Failed(val reason: String) : Result()
    }

    private data class Sample(
        val id: String,
        val patientToken: String,
        val directory: File,
        val width: Int,
        val height: Int
    )

    fun export(destination: File): Result = synchronized(EXPORT_LOCK) {
        exportLocked(destination)
    }

    private fun exportLocked(destination: File): Result {
        val target = try { destination.canonicalFile } catch (_: IOException) {
            return Result.Rejected("invalid_export_destination")
        }
        if (!target.path.startsWith(appRoot.path + File.separator)) {
            return Result.Rejected("export_must_remain_in_app_private_storage")
        }
        if (target.exists()) return Result.Rejected("export_destination_already_exists")
        if (!sourceRoot.isDirectory) return Result.Rejected("approved_dataset_not_found")

        val sampleDirs = sourceRoot.listFiles()
            ?.filter { it.isDirectory && !it.name.startsWith(".pending-") }
            ?.sortedBy { it.name }
            ?: return Result.Failed("approved_dataset_listing_failed")
        if (sampleDirs.isEmpty()) return Result.Rejected("approved_dataset_is_empty")

        val staging = File(target.parentFile, target.name + ".pending")
        if (staging.exists() || !staging.mkdirs()) return Result.Failed("export_staging_unavailable")
        val temp = File(appRoot, ".coronary-export-tmp")
        if (temp.exists() && !temp.deleteRecursively()) {
            staging.deleteRecursively()
            return Result.Failed("export_temp_cleanup_failed")
        }
        if (!temp.mkdirs()) {
            staging.deleteRecursively()
            return Result.Failed("export_temp_unavailable")
        }

        return try {
            val samples = sampleDirs.map { directory ->
                readAndValidateSample(directory, temp)
            }
            val patientTokens = samples.map { it.patientToken }.distinct().sortedBy { sha256(it.toByteArray()) }
            if (patientTokens.size < 3) {
                throw ExportRejected("at_least_three_distinct_patient_groups_required")
            }
            val splitByPatient = patientTokens.mapIndexed { index, token ->
                token to listOf("train", "val", "test")[index % 3]
            }.toMap()

            val imagesDir = File(staging, "images").apply { mkdirs() }
            val masksDir = File(staging, "masks").apply { mkdirs() }
            val manifestRows = mutableListOf<String>()
            val reviewRows = mutableListOf<String>()

            samples.forEach { sample ->
                val frameEncrypted = File(sample.directory, "frame.caim")
                val maskEncrypted = File(sample.directory, "mask.u8.caim")
                val framePlain = File(temp, "${sample.id}.frame")
                val maskPlain = File(temp, "${sample.id}.mask")
                val imageOut = File(imagesDir, "${sample.id}.png")
                val maskOut = File(masksDir, "${sample.id}.png")
                try {
                    EncryptedMediaStore.decryptToFile(frameEncrypted, framePlain)
                    EncryptedMediaStore.decryptToFile(maskEncrypted, maskPlain)
                    if (!sha256(framePlain).equals(sample.id, ignoreCase = true)) {
                        throw ExportRejected("sample_${sample.id}_source_digest_mismatch")
                    }
                    val maskBytes = maskPlain.readBytes()
                    if (maskBytes.size.toLong() != sample.width.toLong() * sample.height.toLong()) {
                        throw ExportRejected("sample_${sample.id}_mask_size_mismatch")
                    }
                    if (maskBytes.any { (it.toInt() and 0xff) !in 0..2 }) {
                        throw ExportRejected("sample_${sample.id}_mask_has_unknown_labels")
                    }
                    writeRgbPng(framePlain, imageOut, sample.width, sample.height)
                    GrayscalePngWriter.write(maskOut, sample.width, sample.height, maskBytes)
                    maskBytes.fill(0)
                } finally {
                    framePlain.delete()
                    maskPlain.delete()
                }
                val split = splitByPatient.getValue(sample.patientToken)
                val imagePath = "images/${sample.id}.png"
                val maskPath = "masks/${sample.id}.png"
                manifestRows += csvRow(listOf(split, sample.patientToken, imagePath, maskPath))
                reviewRows += csvRow(listOf(imagePath, maskPath, sample.patientToken, split, "unreviewed"))
            }

            File(staging, "manifest.csv").writeText(
                (listOf("split,patient_id,image_path,mask_path") + manifestRows).joinToString("\n") + "\n",
                Charsets.UTF_8
            )
            File(staging, "mask-review.csv").writeText(
                (listOf("image_path,mask_path,patient_id,split,decision") + reviewRows).joinToString("\n") + "\n",
                Charsets.UTF_8
            )
            File(staging, "EXPORT_README.txt").writeText(
                "CORONARY AI research dataset export\n" +
                    "Images are PNG. Masks are single-channel grayscale PNG: 0=background, 1=vessel lumen, 2=lesion region.\n" +
                    "All review decisions start as unreviewed. Review every pair with training/review_masks.py and accept only after qualified review.\n" +
                    "Patient grouping tokens are pseudonymous; keep any re-identification mapping separately under institutional control.\n" +
                    "This export contains plaintext data in app-private storage. Delete it after controlled transfer/use.\n" +
                    "Research only; no clinical validity is implied.\n",
                Charsets.UTF_8
            )
            if (!staging.renameTo(target)) throw IOException("Could not publish dataset export.")
            Result.Exported(target, samples.size, patientTokens.size)
        } catch (rejected: ExportRejected) {
            staging.deleteRecursively()
            Result.Rejected(rejected.message ?: "dataset_export_rejected")
        } catch (error: Exception) {
            staging.deleteRecursively()
            Result.Failed(error.message ?: "dataset_export_failed")
        } finally {
            temp.deleteRecursively()
        }
    }

    private fun readAndValidateSample(directory: File, temp: File): Sample {
        if (!directory.name.matches(Regex("^[a-fA-F0-9]{64}$"))) {
            throw ExportRejected("invalid_sample_directory_name")
        }
        val manifestFile = File(temp, "${directory.name}.manifest")
        val auditFile = File(temp, "${directory.name}.audit")
        try {
            EncryptedMediaStore.decryptToFile(File(directory, "manifest.caim"), manifestFile)
            EncryptedMediaStore.decryptToFile(File(directory, "audit.caim"), auditFile)
            val manifest = JSONObject(manifestFile.readText(Charsets.UTF_8))
            val id = manifest.getString("sampleId")
            val digest = manifest.getString("frameSha256")
            val patient = manifest.getString("patientGroupToken")
            val width = manifest.getInt("sourceWidth")
            val height = manifest.getInt("sourceHeight")
            if (id != directory.name || !digest.equals(id, true)) {
                throw ExportRejected("sample_manifest_identity_mismatch")
            }
            if (!patient.matches(Regex("^[A-Za-z0-9_-]{16,64}$"))) {
                throw ExportRejected("sample_patient_group_token_invalid")
            }
            val reviewStatus = manifest.getString("reviewStatus")
            if (reviewStatus != "ACCEPTED" && reviewStatus != "EDITED") {
                throw ExportRejected("sample_review_not_accepted")
            }
            val reviewerId = manifest.getString("reviewerId")
            if (reviewerId.isBlank()) {
                throw ExportRejected("sample_reviewer_provenance_missing")
            }
            val audit = JSONObject(auditFile.readText(Charsets.UTF_8))
            if (audit.getString("event") != "approved_sample_admitted" ||
                audit.getString("sampleId") != id ||
                audit.getString("reviewStatus") != reviewStatus ||
                audit.getString("reviewerId") != reviewerId
            ) throw ExportRejected("sample_audit_provenance_mismatch")
            if (manifest.getString("task") != "VESSEL_SEGMENTATION" ||
                !manifest.getBoolean("researchOnly") ||
                !manifest.getBoolean("deidentifiedAttested") ||
                !manifest.getBoolean("researchUseAuthorized")
            ) throw ExportRejected("sample_manifest_not_eligible_for_research_export")
            if (width <= 0 || height <= 0 || width.toLong() * height.toLong() > 16_777_216L) {
                throw ExportRejected("sample_dimensions_invalid")
            }
            return Sample(id, patient, directory, width, height)
        } finally {
            manifestFile.delete()
            auditFile.delete()
        }
    }

    private fun writeRgbPng(source: File, destination: File, width: Int, height: Int) {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(source.absolutePath, bounds)
        if (bounds.outWidth != width || bounds.outHeight != height) {
            throw ExportRejected("source_frame_dimensions_changed")
        }
        if (bounds.outMimeType !in setOf("image/png", "image/jpeg")) {
            throw ExportRejected("source_frame_format_not_supported")
        }
        val options = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
        val bitmap = BitmapFactory.decodeFile(source.absolutePath, options)
            ?: throw ExportRejected("source_frame_decode_failed")
        try {
            if (bitmap.width != width || bitmap.height != height) {
                throw ExportRejected("source_frame_dimensions_changed")
            }
            FileOutputStream(destination).use { output ->
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) {
                    throw IOException("Could not encode exported image PNG.")
                }
                output.fd.sync()
            }
        } finally {
            bitmap.recycle()
        }
    }

    private fun csvRow(values: List<String>): String =
        values.joinToString(",") { value -> "\"${value.replace("\"", "\"\"")}\"" }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(8192)
            try {
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                }
            } finally {
                buffer.fill(0)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private class ExportRejected(message: String) : Exception(message)

    companion object {
        private val EXPORT_LOCK = Any()
    }
}

/** Minimal PNG encoder that guarantees PNG color type 0 (8-bit grayscale). */
internal object GrayscalePngWriter {
    private val signature = byteArrayOf(
        0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a
    )

    fun write(file: File, width: Int, height: Int, pixels: ByteArray) {
        require(width > 0 && height > 0 && pixels.size.toLong() == width.toLong() * height.toLong())
        FileOutputStream(file).use { fileOutput ->
            val output = DataOutputStream(BufferedOutputStream(fileOutput))
            output.write(signature)
            val ihdr = ByteArrayOutputStream().also { bytes ->
                DataOutputStream(bytes).use { header ->
                    header.writeInt(width)
                    header.writeInt(height)
                    header.writeByte(8) // bit depth
                    header.writeByte(0) // grayscale color type
                    header.writeByte(0) // compression
                    header.writeByte(0) // filter
                    header.writeByte(0) // interlace
                }
            }.toByteArray()
            writeChunk(output, "IHDR", ihdr)

            val compressed = ByteArrayOutputStream()
            DeflaterOutputStream(compressed).use { deflater ->
                val row = ByteArray(width + 1)
                row[0] = 0 // PNG filter None
                for (y in 0 until height) {
                    System.arraycopy(pixels, y * width, row, 1, width)
                    deflater.write(row)
                }
                row.fill(0)
            }
            writeChunk(output, "IDAT", compressed.toByteArray())
            writeChunk(output, "IEND", ByteArray(0))
            output.flush()
            fileOutput.fd.sync()
        }
    }

    private fun writeChunk(output: DataOutputStream, type: String, data: ByteArray) {
        val typeBytes = type.toByteArray(Charsets.US_ASCII)
        output.writeInt(data.size)
        output.write(typeBytes)
        output.write(data)
        val crc = CRC32()
        crc.update(typeBytes)
        crc.update(data)
        output.writeInt(crc.value.toInt())
    }
}
