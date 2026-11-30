package com.coronaryai.imaging

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Test

class LocalModelPackageInstallerTest {
    private val artifactName = "coronary-segmentation.tflite"
    private val artifactBytes = byteArrayOf(3, 1, 4, 1, 5, 9, 2, 6)

    private fun contract(bytes: ByteArray = artifactBytes) = LocalModelPackageContract(
        schemaVersion = 1,
        taskId = LocalModelPackageContract.CORONARY_SEGMENTATION_TASK,
        modelId = "coronary-segmentation",
        version = "0.1.0",
        artifactFileName = artifactName,
        sha256 = digest(bytes),
        inputWidth = 512,
        inputHeight = 512,
        inputColorSpace = "RGB",
        inputNormalization = "RGB_FLOAT32_0_1",
        outputShape = listOf(1, 128, 128, 4),
        outputLabels = listOf("background", "LAD", "LCX", "RCA"),
        outputSemantics = "research-only segmentation scores"
    )

    private fun zip(vararg entries: Pair<String, ByteArray>): ByteArray {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { stream ->
            entries.forEach { (name, bytes) ->
                stream.putNextEntry(ZipEntry(name))
                stream.write(bytes)
                stream.closeEntry()
            }
        }
        return output.toByteArray()
    }

    @Test
    fun installsSingleVerifiedArtifactIntoPrivateRoot() {
        val root = createTempDirectory("coronary-model-install").toFile()
        try {
            val result = LocalModelPackageInstaller.install(
                ByteArrayInputStream(zip(artifactName to artifactBytes)),
                contract(),
                root
            )
            assertTrue(result is LocalModelPackageInstallResult.Installed)
            val model = (result as LocalModelPackageInstallResult.Installed).model
            assertEquals(digest(artifactBytes), model.verifiedSha256)
            assertEquals(artifactBytes.size.toLong(), model.fileSizeBytes)
            assertArrayEquals(
                artifactBytes,
                File(root, "coronary-segmentation-0.1.0/$artifactName").readBytes()
            )
            assertTrue(root.listFiles()!!.none { it.name.startsWith(".staging-") })
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun rejectsUnexpectedAndTraversalZipEntries() {
        listOf("../escape.tflite", "nested/$artifactName", "notes.txt").forEach { entryName ->
            val root = createTempDirectory("coronary-model-install").toFile()
            try {
                val result = LocalModelPackageInstaller.install(
                    ByteArrayInputStream(zip(entryName to artifactBytes)),
                    contract(),
                    root
                )
                assertTrue(result is LocalModelPackageInstallResult.Rejected)
                assertFalse(File(root.parentFile, "escape.tflite").exists())
                assertTrue(root.listFiles()!!.isEmpty())
            } finally {
                root.deleteRecursively()
            }
        }
    }

    @Test
    fun rejectsMultipleEntriesAndDuplicateArtifact() {
        val root = createTempDirectory("coronary-model-install").toFile()
        try {
            val result = LocalModelPackageInstaller.install(
                ByteArrayInputStream(
                    zip(artifactName to artifactBytes, "extra.bin" to byteArrayOf(1))
                ),
                contract(),
                root
            )
            assertTrue(result is LocalModelPackageInstallResult.Rejected)
            assertTrue(root.listFiles()!!.isEmpty())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun rejectsDigestMismatchAndCleansStagingFiles() {
        val root = createTempDirectory("coronary-model-install").toFile()
        try {
            val result = LocalModelPackageInstaller.install(
                ByteArrayInputStream(zip(artifactName to byteArrayOf(9, 9, 9))),
                contract(),
                root
            )
            assertTrue(result is LocalModelPackageInstallResult.Rejected)
            assertTrue(root.listFiles()!!.isEmpty())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun rejectsOversizedArtifactAndArchive() {
        val root = createTempDirectory("coronary-model-install").toFile()
        try {
            val tooLarge = LocalModelPackageInstaller.install(
                ByteArrayInputStream(zip(artifactName to artifactBytes)),
                contract(),
                root,
                maxModelBytes = 4
            )
            assertTrue(tooLarge is LocalModelPackageInstallResult.Rejected)
            assertTrue(root.listFiles()!!.isEmpty())

            val archiveLimit = LocalModelPackageInstaller.install(
                ByteArrayInputStream(zip(artifactName to artifactBytes)),
                contract(),
                root,
                maxArchiveBytes = 10
            )
            assertTrue(archiveLimit is LocalModelPackageInstallResult.Rejected)
            assertTrue(root.listFiles()!!.isEmpty())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun refusesToOverwriteAnInstalledModelVersion() {
        val root = createTempDirectory("coronary-model-install").toFile()
        try {
            val target = File(root, "coronary-segmentation-0.1.0")
            assertTrue(target.mkdir())
            File(target, "keep.txt").writeText("preserve")
            val result = LocalModelPackageInstaller.install(
                ByteArrayInputStream(zip(artifactName to artifactBytes)),
                contract(),
                root
            )
            assertTrue(result is LocalModelPackageInstallResult.Rejected)
            assertEquals("preserve", File(target, "keep.txt").readText())
        } finally {
            root.deleteRecursively()
        }
    }

    private fun digest(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }
}
