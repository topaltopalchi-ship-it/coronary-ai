package com.coronaryai.imaging

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Test

class LocalModelPackageInstallerTest {
    private val artifactName = "coronary-segmentation.tflite"
    private val artifactBytes = byteArrayOf(3, 1, 4, 1, 5, 9, 2, 6)
    private fun digest(bytes: ByteArray) =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun manifest(bytes: ByteArray = artifactBytes) = """
        {"schemaVersion":1,"taskId":"coronary_frame_segmentation",
        "modelId":"coronary-segmentation","version":"0.1.0",
        "artifactFileName":"$artifactName","sha256":"${digest(bytes)}",
        "inputWidth":512,"inputHeight":512,"inputColorSpace":"RGB",
        "inputNormalization":"RGB_FLOAT32_0_1","outputShape":[1,128,128,4],
        "outputLabels":["background","LAD","LCX","RCA"],
        "outputSemantics":"research-only segmentation scores"}
    """.trimIndent().toByteArray(Charsets.UTF_8)

    private fun zip(vararg entries: Pair<String, ByteArray>): ByteArray {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { stream ->
            entries.forEach { (name, bytes) ->
                stream.putNextEntry(ZipEntry(name)); stream.write(bytes); stream.closeEntry()
            }
        }
        return output.toByteArray()
    }

    private fun install(root: File) = LocalModelPackageInstaller.install(
        ByteArrayInputStream(zip("manifest.json" to manifest(), artifactName to artifactBytes)), root
    )

    @Test fun installsManifestBoundArtifact() {
        val root = Files.createTempDirectory("model-install").toFile()
        try {
            val result = install(root)
            assertTrue(result is LocalModelPackageInstallResult.Installed)
            val model = (result as LocalModelPackageInstallResult.Installed).model
            assertEquals(digest(artifactBytes), model.verifiedSha256)
            val installedDir = File(root, "coronary-segmentation-0.1.0")
            assertArrayEquals(artifactBytes, File(installedDir, artifactName).readBytes())
            assertTrue(File(installedDir, "manifest.json").isFile)
            val reverified = LocalModelPackageRepository.verifyInstalled(installedDir)
            assertTrue(reverified is ModelVerificationResult.Verified)
            assertTrue(root.listFiles()!!.none { it.name.startsWith(".staging-") })
        } finally { root.deleteRecursively() }
    }

    @Test fun rejectsMissingOrMisorderedManifest() {
        val root = Files.createTempDirectory("model-install").toFile()
        try {
            val result = LocalModelPackageInstaller.install(
                ByteArrayInputStream(zip(artifactName to artifactBytes)), root
            )
            assertTrue(result is LocalModelPackageInstallResult.Rejected)
            assertTrue(root.listFiles()!!.isEmpty())
        } finally { root.deleteRecursively() }
    }

    @Test fun rejectsTraversalAndUnexpectedArtifactNames() {
        listOf("../escape.tflite", "nested/$artifactName", "notes.txt").forEach { name ->
            val root = Files.createTempDirectory("model-install").toFile()
            try {
                val result = LocalModelPackageInstaller.install(
                    ByteArrayInputStream(zip("manifest.json" to manifest(), name to artifactBytes)), root
                )
                assertTrue(result is LocalModelPackageInstallResult.Rejected)
                assertFalse(File(root.parentFile, "escape.tflite").exists())
                assertTrue(root.listFiles()!!.isEmpty())
            } finally { root.deleteRecursively() }
        }
    }

    @Test fun rejectsExtraEntries() {
        val root = Files.createTempDirectory("model-install").toFile()
        try {
            val result = LocalModelPackageInstaller.install(
                ByteArrayInputStream(zip(
                    "manifest.json" to manifest(), artifactName to artifactBytes,
                    "extra.bin" to byteArrayOf(1)
                )), root
            )
            assertTrue(result is LocalModelPackageInstallResult.Rejected)
            assertTrue(root.listFiles()!!.isEmpty())
        } finally { root.deleteRecursively() }
    }

    @Test fun rejectsDigestMismatchAndCleansStaging() {
        val root = Files.createTempDirectory("model-install").toFile()
        try {
            val altered = byteArrayOf(9, 9, 9)
            val result = LocalModelPackageInstaller.install(
                ByteArrayInputStream(zip("manifest.json" to manifest(), artifactName to altered)), root
            )
            assertTrue(result is LocalModelPackageInstallResult.Rejected)
            assertTrue(root.listFiles()!!.isEmpty())
        } finally { root.deleteRecursively() }
    }

    @Test fun rejectsOversizedArtifactAndArchive() {
        val root = Files.createTempDirectory("model-install").toFile()
        try {
            val archive = zip("manifest.json" to manifest(), artifactName to artifactBytes)
            val tooLarge = LocalModelPackageInstaller.install(ByteArrayInputStream(archive), root, maxModelBytes = 4)
            assertTrue(tooLarge is LocalModelPackageInstallResult.Rejected)
            assertTrue(root.listFiles()!!.isEmpty())
            val archiveLimit = LocalModelPackageInstaller.install(ByteArrayInputStream(archive), root, maxArchiveBytes = 10)
            assertTrue(archiveLimit is LocalModelPackageInstallResult.Rejected)
            assertTrue(root.listFiles()!!.isEmpty())
        } finally { root.deleteRecursively() }
    }

    @Test fun refusesToOverwriteInstalledVersion() {
        val root = Files.createTempDirectory("model-install").toFile()
        try {
            val target = File(root, "coronary-segmentation-0.1.0")
            assertTrue(target.mkdir())
            File(target, "keep.txt").writeText("preserve")
            assertTrue(install(root) is LocalModelPackageInstallResult.Rejected)
            assertEquals("preserve", File(target, "keep.txt").readText())
        } finally { root.deleteRecursively() }
    }
}
