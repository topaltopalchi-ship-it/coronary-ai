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

class LocalModelPackageRepositoryTest {
    private class RecordingEngine : LocalInferenceEngine {
        var loaded = false
        override fun load(model: VerifiedLocalModel) { loaded = true }
        override fun run(input: ModelTensor): FloatArray = FloatArray(1 * 8 * 8 * 2)
        override fun close() { loaded = false }
    }

    private val bytes = "synthetic-not-a-clinical-model".toByteArray()
    private val filename = "research.tflite"
    private fun hash() = MessageDigest.getInstance("SHA-256").digest(bytes)
        .joinToString("") { "%02x".format(it) }

    private fun install(root: File): File {
        val manifest = """
            {"schemaVersion":1,"taskId":"coronary_frame_segmentation",
            "modelId":"research","version":"1.0.0","artifactFileName":"$filename",
            "sha256":"${hash()}","inputWidth":64,"inputHeight":64,
            "inputColorSpace":"RGB","inputNormalization":"RGB_FLOAT32_0_1",
            "outputShape":[1,8,8,2],"outputLabels":["background","vessel"],
            "outputSemantics":"synthetic research fixture only"}
        """.trimIndent().toByteArray()
        val archive = ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { zip ->
                zip.putNextEntry(ZipEntry("manifest.json")); zip.write(manifest); zip.closeEntry()
                zip.putNextEntry(ZipEntry(filename)); zip.write(bytes); zip.closeEntry()
            }
        }.toByteArray()
        val result = LocalModelPackageInstaller.install(ByteArrayInputStream(archive), root)
        assertTrue(result is LocalModelPackageInstallResult.Installed)
        return File(root, "research-1.0.0")
    }

    @Test fun rediscoversAndLoadsOnlyReverifiedPackageIntoRuntime() {
        val root = Files.createTempDirectory("model-repository").toFile()
        val engine = RecordingEngine()
        val runtime = LocalModelRuntime(engine)
        try {
            val installed = install(root)
            val discovered = LocalModelPackageRepository.listVerified(root)
            assertEquals(1, discovered.size)
            assertEquals("research", discovered.single().descriptor.modelId)

            val loaded = LocalModelPackageRepository.loadIntoRuntime(installed, runtime)
            assertTrue(loaded is ModelVerificationResult.Verified)
            assertTrue(engine.loaded)
            assertEquals(LocalRuntimeState.LOADED, runtime.state())
        } finally {
            runtime.close()
            root.deleteRecursively()
        }
    }

    @Test fun rejectsTamperedArtifactBeforeRuntimeLoad() {
        val root = Files.createTempDirectory("model-repository").toFile()
        val engine = RecordingEngine()
        val runtime = LocalModelRuntime(engine)
        try {
            val installed = install(root)
            File(installed, filename).writeText("tampered")
            val result = LocalModelPackageRepository.loadIntoRuntime(installed, runtime)
            assertTrue(result is ModelVerificationResult.Rejected)
            assertFalse(engine.loaded)
            assertEquals(LocalRuntimeState.UNLOADED, runtime.state())
            assertTrue(LocalModelPackageRepository.listVerified(root).isEmpty())
        } finally {
            runtime.close()
            root.deleteRecursively()
        }
    }
    @Test fun rejectsManifestSymlinkEscapingPackageDirectory() {
        val root = Files.createTempDirectory("model-repository").toFile()
        val outside = Files.createTempDirectory("model-manifest-outside").toFile()
        try {
            val packageDir = File(root, "escaped-package")
            assertTrue(packageDir.mkdir())
            val outsideManifest = File(outside, "manifest.json")
            outsideManifest.writeText("{}")
            Files.createSymbolicLink(
                File(packageDir, "manifest.json").toPath(),
                outsideManifest.toPath()
            )
            val result = LocalModelPackageRepository.verifyInstalled(packageDir)
            assertTrue(result is ModelVerificationResult.Rejected)
        } finally {
            root.deleteRecursively()
            outside.deleteRecursively()
        }
    }

}
