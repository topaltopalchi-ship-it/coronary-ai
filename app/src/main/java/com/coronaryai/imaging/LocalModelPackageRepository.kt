package com.coronaryai.imaging

import java.io.File

/**
 * Re-discovers installed packages from app-private storage and re-verifies their
 * manifest and artifact before a caller may hand the descriptor to LocalModelRuntime.
 * This is integrity verification, not publisher authentication or clinical validation.
 */
object LocalModelPackageRepository {
    fun listVerified(privateModelRoot: File): List<VerifiedLocalModel> {
        val root = privateModelRoot.canonicalFile
        if (!root.isDirectory) return emptyList()
        return root.listFiles()
            .orEmpty()
            .asSequence()
            .filter { it.isDirectory && it.canonicalFile.parentFile == root }
            .mapNotNull { directory ->
                (verifyInstalled(directory) as? ModelVerificationResult.Verified)?.model
            }
            .sortedWith(compareBy({ it.descriptor.modelId }, { it.descriptor.version }))
            .toList()
    }

    fun verifyInstalled(packageDirectory: File): ModelVerificationResult {
        return try {
            val directory = packageDirectory.canonicalFile
            require(directory.isDirectory) { "Installed package directory is unavailable." }
            val root = directory.parentFile?.canonicalFile
                ?: throw IllegalArgumentException("Invalid installed package directory.")
            require(directory.parentFile == root) { "Invalid installed package location." }
            val manifestFile = File(directory, "manifest.json")
            require(manifestFile.canonicalFile.parentFile == directory) {
                "Installed model manifest must remain inside its package directory."
            }
            require(manifestFile.isFile && manifestFile.length() in 1..LocalModelPackageManifestReader.MAX_MANIFEST_BYTES.toLong()) {
                "Installed model manifest is missing or oversized."
            }
            val manifestBytes = manifestFile.readBytes()
            val contract = LocalModelPackageManifestReader.parse(manifestBytes)
            contract.verifyArtifact(directory)
        } catch (failure: Exception) {
            ModelVerificationResult.Rejected(
                "Installed model package rejected: " + (failure.message ?: "verification failed")
            )
        }
    }

    /** Reads semantic roles from the exact installed manifest; never infers them from labels. */
    fun readSegmentationSpec(packageDirectory: File): CoronarySegmentationSpecResult {
        return try {
            val directory = packageDirectory.canonicalFile
            require(directory.isDirectory) { "Installed package directory is unavailable." }
            val manifest = File(directory, "manifest.json").canonicalFile
            require(manifest.parentFile == directory && manifest.isFile &&
                manifest.length() in 1..LocalModelPackageManifestReader.MAX_MANIFEST_BYTES.toLong()
            ) { "Installed model manifest is missing or invalid." }
            LocalModelPackageManifestReader.parse(manifest.readBytes())
                .toCoronarySegmentationSpec()
        } catch (failure: Exception) {
            CoronarySegmentationSpecResult.Rejected(
                "Cannot read model semantic contract: " + (failure.message ?: "invalid manifest")
            )
        }
    }

    /** Re-verifies bytes immediately before delegating the descriptor to the local runtime. */
    fun loadIntoRuntime(
        packageDirectory: File,
        runtime: LocalModelRuntime
    ): ModelVerificationResult {
        val verified = verifyInstalled(packageDirectory)
        if (verified !is ModelVerificationResult.Verified) return verified
        return runtime.load(verified.model.descriptor)
    }
}
