package com.coronaryai.imaging

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import java.util.zip.ZipInputStream

sealed class LocalModelPackageInstallResult {
    data class Installed(val model: VerifiedLocalModel) : LocalModelPackageInstallResult()
    data class Rejected(val reason: String) : LocalModelPackageInstallResult()
}

/**
 * Installs a ZIP containing exactly two ordered entries: manifest.json, then its
 * declared .tflite artifact. The artifact is SHA-256 verified before an atomic rename.
 * No model is loaded or executed. A digest does not authenticate the publisher or
 * establish clinical validity.
 */
object LocalModelPackageInstaller {
    const val DEFAULT_MAX_ARCHIVE_BYTES = 520L * 1024L * 1024L
    const val DEFAULT_MAX_MODEL_BYTES = LocalModelArtifactVerifier.DEFAULT_MAX_MODEL_BYTES
    private const val COPY_BUFFER_BYTES = 64 * 1024

    fun install(
        archive: InputStream,
        privateModelRoot: File,
        maxArchiveBytes: Long = DEFAULT_MAX_ARCHIVE_BYTES,
        maxModelBytes: Long = DEFAULT_MAX_MODEL_BYTES
    ): LocalModelPackageInstallResult {
        var stagingDirectory: File? = null
        var installedDirectory: File? = null
        try {
            if (maxArchiveBytes <= 0L || maxModelBytes <= 0L) {
                throw IOException("Invalid package size limits")
            }
            if (!privateModelRoot.exists() &&
                !privateModelRoot.mkdirs() && !privateModelRoot.isDirectory
            ) throw IOException("Private model storage is unavailable")
            val root = privateModelRoot.canonicalFile
            if (!root.isDirectory) throw IOException("Private model storage is unavailable")

            val staging = File(root, ".staging-${UUID.randomUUID()}").canonicalFile
            if (staging.parentFile != root || !staging.mkdir()) {
                throw IOException("Cannot create private staging directory")
            }
            stagingDirectory = staging

            val zip = ZipInputStream(
                BufferedInputStream(CountingInputStream(archive, maxArchiveBytes))
            )
            lateinit var contract: LocalModelPackageContract
            zip.use { input ->
                val manifestEntry = input.nextEntry
                    ?: throw IOException("Package is missing manifest.json")
                if (manifestEntry.isDirectory || manifestEntry.name != "manifest.json") {
                    throw IOException("The first package entry must be manifest.json")
                }
                val manifestBytes = readBounded(input, LocalModelPackageManifestReader.MAX_MANIFEST_BYTES)
                input.closeEntry()
                contract = try {
                    LocalModelPackageManifestReader.parse(manifestBytes)
                } catch (failure: Exception) {
                    throw IOException("Invalid model manifest: " + (failure.message ?: "parse failed"))
                }
                // Retain the exact manifest beside the artifact so installed packages
                // can be re-verified after app restarts.
                FileOutputStream(File(staging, "manifest.json")).use { manifestOutput ->
                    manifestOutput.write(manifestBytes)
                    manifestOutput.fd.sync()
                }

                val artifactEntry = input.nextEntry
                    ?: throw IOException("Package is missing its model artifact")
                if (artifactEntry.isDirectory || artifactEntry.name != contract.artifactFileName) {
                    throw IOException("Second package entry must match manifest artifactFileName")
                }
                if (artifactEntry.size > maxModelBytes) {
                    throw IOException("Model artifact exceeds size limit")
                }
                val outputFile = File(staging, contract.artifactFileName).canonicalFile
                if (outputFile.parentFile != staging) throw IOException("Unsafe model artifact path")
                FileOutputStream(outputFile).use { output ->
                    val buffer = ByteArray(COPY_BUFFER_BYTES)
                    var extractedBytes = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        extractedBytes += count
                        if (extractedBytes > maxModelBytes) {
                            throw IOException("Model artifact exceeds size limit")
                        }
                        output.write(buffer, 0, count)
                    }
                    if (extractedBytes == 0L) throw IOException("Model artifact is empty")
                    output.fd.sync()
                }
                input.closeEntry()
                if (input.nextEntry != null) {
                    throw IOException("Package must contain exactly manifest.json and one model artifact")
                }
            }

            val staged = contract.verifyArtifact(staging, maxModelBytes)
            if (staged !is ModelVerificationResult.Verified) {
                throw IOException((staged as ModelVerificationResult.Rejected).reason)
            }
            val destination = File(root, "${contract.modelId}-${contract.version}").canonicalFile
            if (destination.parentFile != root) throw IOException("Invalid model destination")
            if (destination.exists()) throw IOException("This model version is already installed")

            Files.move(staging.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE)
            stagingDirectory = null
            installedDirectory = destination
            val verified = contract.verifyArtifact(destination, maxModelBytes)
            if (verified !is ModelVerificationResult.Verified) {
                throw IOException(
                    "Installed model failed final verification: " +
                        (verified as ModelVerificationResult.Rejected).reason
                )
            }
            installedDirectory = null
            return LocalModelPackageInstallResult.Installed(verified.model)
        } catch (failure: Exception) {
            return LocalModelPackageInstallResult.Rejected(
                failure.message ?: "Local model package installation failed"
            )
        } finally {
            try { archive.close() } catch (_: Exception) { }
            stagingDirectory?.deleteRecursively()
            installedDirectory?.deleteRecursively()
        }
    }

    private fun readBounded(input: InputStream, limit: Int): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(4096)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            if (output.size() > limit - count) throw IOException("Manifest exceeds the size limit")
            output.write(buffer, 0, count)
        }
        return output.toByteArray()
    }

    private class CountingInputStream(input: InputStream, private val maxBytes: Long) :
        FilterInputStream(input) {
        private var bytesRead = 0L
        override fun read(): Int {
            val value = super.read()
            if (value >= 0) addBytes(1)
            return value
        }
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            val count = super.read(buffer, offset, length)
            if (count > 0) addBytes(count.toLong())
            return count
        }
        private fun addBytes(count: Long) {
            if (bytesRead > maxBytes - count) throw IOException("Package archive exceeds size limit")
            bytesRead += count
        }
    }
}
