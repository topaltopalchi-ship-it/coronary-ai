package com.coronaryai.imaging

import java.io.BufferedInputStream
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
 * Installs a one-artifact ZIP into app-private local storage.
 *
 * The caller must supply a contract that has already been parsed from its manifest.
 * This installer deliberately accepts exactly one ZIP entry whose name exactly matches
 * the contract's plain artifact filename. It rejects directories, extra entries,
 * duplicate entries, path traversal, oversized archives and oversized model files.
 *
 * The extracted artifact is verified before an atomic directory rename. No model is
 * loaded or executed. A SHA-256 match proves byte integrity against the supplied
 * contract; it does not authenticate the publisher or make a model clinically valid.
 *
 * The supplied [archive] is consumed and closed by this method, including on early rejection.
 */
object LocalModelPackageInstaller {
    const val DEFAULT_MAX_ARCHIVE_BYTES = 520L * 1024L * 1024L
    const val DEFAULT_MAX_MODEL_BYTES = LocalModelArtifactVerifier.DEFAULT_MAX_MODEL_BYTES
    private const val COPY_BUFFER_BYTES = 64 * 1024

    fun install(
        archive: InputStream,
        contract: LocalModelPackageContract,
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

            // Validate metadata and root before extracting any untrusted archive bytes.
            if (!privateModelRoot.exists() &&
                !privateModelRoot.mkdirs() && !privateModelRoot.isDirectory
            ) {
                throw IOException("Private model storage is unavailable")
            }
            contract.toDescriptor(privateModelRoot)

            val root = privateModelRoot.canonicalFile
            if (!root.isDirectory) throw IOException("Private model storage is unavailable")

            val destinationName = "${contract.modelId}-${contract.version}"
            val destination = File(root, destinationName).canonicalFile
            if (destination.parentFile != root) throw IOException("Invalid model destination")
            if (destination.exists()) throw IOException("This model version is already installed")

            val staging = File(root, ".staging-${UUID.randomUUID()}").canonicalFile
            if (staging.parentFile != root || !staging.mkdir()) {
                throw IOException("Cannot create private staging directory")
            }
            stagingDirectory = staging

            val zip = ZipInputStream(
                BufferedInputStream(CountingInputStream(archive, maxArchiveBytes))
            )
            zip.use { input ->
                var entryCount = 0
                var extractedBytes = 0L
                val buffer = ByteArray(COPY_BUFFER_BYTES)

                while (true) {
                    val entry = input.nextEntry ?: break
                    entryCount += 1
                    if (entryCount != 1 || entry.isDirectory || entry.name != contract.artifactFileName) {
                        throw IOException("Package must contain exactly the declared model artifact")
                    }
                    if (entry.size > maxModelBytes) throw IOException("Model artifact exceeds size limit")

                    val outputFile = File(staging, contract.artifactFileName).canonicalFile
                    if (outputFile.parentFile != staging) throw IOException("Unsafe model artifact path")
                    FileOutputStream(outputFile).use { output ->
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            extractedBytes += count
                            if (extractedBytes > maxModelBytes) {
                                throw IOException("Model artifact exceeds size limit")
                            }
                            output.write(buffer, 0, count)
                        }
                        output.fd.sync()
                    }
                    input.closeEntry()
                }

                if (entryCount != 1 || extractedBytes <= 0L) {
                    throw IOException("Package does not contain one non-empty model artifact")
                }
            }

            val stagedVerification = contract.verifyArtifact(staging, maxModelBytes)
            if (stagedVerification !is ModelVerificationResult.Verified) {
                val reason = (stagedVerification as ModelVerificationResult.Rejected).reason
                throw IOException(reason)
            }

            // Same-filesystem directory rename: do not fall back to a non-atomic copy.
            Files.move(staging.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE)
            stagingDirectory = null
            installedDirectory = destination

            val finalVerification = contract.verifyArtifact(destination, maxModelBytes)
            if (finalVerification !is ModelVerificationResult.Verified) {
                val reason = (finalVerification as ModelVerificationResult.Rejected).reason
                throw IOException("Installed model failed final verification: $reason")
            }
            installedDirectory = null
            return LocalModelPackageInstallResult.Installed(finalVerification.model)
        } catch (failure: Exception) {
            return LocalModelPackageInstallResult.Rejected(
                failure.message ?: "Local model package installation failed"
            )
        } finally {
            try {
                archive.close()
            } catch (_: Exception) {
                // Preserve the installation result.
            }
            stagingDirectory?.deleteRecursively()
            installedDirectory?.deleteRecursively()
        }
    }

    private class CountingInputStream(
        input: InputStream,
        private val maxBytes: Long
    ) : FilterInputStream(input) {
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
            if (bytesRead > maxBytes - count) {
                throw IOException("Package archive exceeds size limit")
            }
            bytesRead += count
        }
    }
}
