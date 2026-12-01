package com.coronaryai.imaging

import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.Test

class LocalModelPackageContractTest {
    private fun contract(
        artifactFileName: String = "coronary-segmentation.tflite",
        outputShape: List<Int> = listOf(1, 128, 128, 4),
        outputLabels: List<String> = listOf("background", "LAD", "LCX", "RCA"),
        schemaVersion: Int = 1,
        taskId: String = LocalModelPackageContract.CORONARY_SEGMENTATION_TASK,
        sha256: String = "a".repeat(64)
    ) = LocalModelPackageContract(
        schemaVersion = schemaVersion,
        taskId = taskId,
        modelId = "coronary-segmentation",
        version = "0.1.0",
        artifactFileName = artifactFileName,
        sha256 = sha256,
        inputWidth = 512,
        inputHeight = 512,
        inputColorSpace = "RGB",
        inputNormalization = "RGB_FLOAT32_0_1",
        outputShape = outputShape,
        outputLabels = outputLabels,
        outputSemantics = "per-pixel logits; research only"
    )

    @Test
    fun createsSemanticSpecOnlyFromExplicitPerChannelRoles() {
        val explicit = contract(
            outputShape = listOf(1, 128, 128, 3),
            outputLabels = listOf("background", "lumen", "lesion")
        ).copy(outputClassRoles = listOf("background", "vessel_lumen", "lesion_region"))
        val accepted = explicit.toCoronarySegmentationSpec()
        assertTrue(accepted is CoronarySegmentationSpecResult.Accepted)
        val spec = (accepted as CoronarySegmentationSpecResult.Accepted).spec
        assertEquals(1, spec.classIndexFor(CoronarySegmentationRole.VESSEL_LUMEN))
        assertEquals(2, spec.classIndexFor(CoronarySegmentationRole.LESION_REGION))

        val legacy = contract().toCoronarySegmentationSpec()
        assertTrue(legacy is CoronarySegmentationSpecResult.Rejected)
    }

    @Test
    fun rejectsUnknownOrAmbiguousManifestRoles() {
        val unknown = contract().copy(
            outputClassRoles = listOf("background", "LAD", "LCX", "RCA")
        ).toCoronarySegmentationSpec()
        assertTrue(unknown is CoronarySegmentationSpecResult.Rejected)

        val duplicate = contract(
            outputShape = listOf(1, 128, 128, 3),
            outputLabels = listOf("background", "lumen", "second-lumen")
        ).copy(outputClassRoles = listOf("background", "vessel_lumen", "vessel_lumen"))
            .toCoronarySegmentationSpec()
        assertTrue(duplicate is CoronarySegmentationSpecResult.Rejected)
    }

    @Test
    fun createsDescriptorForValidPackageContract() {
        val root = Files.createTempDirectory("coronary-model-package").toFile()
        try {
            val descriptor = contract().toDescriptor(root)
            assertEquals("coronary-segmentation", descriptor.modelId)
            assertEquals(512, descriptor.inputWidth)
            assertEquals(listOf(1, 128, 128, 4), descriptor.outputShape)
            assertEquals(File(root, "coronary-segmentation.tflite").canonicalPath, descriptor.filePath)
            assertEquals("a".repeat(64), descriptor.sha256)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun verifiesExistingArtifactAgainstItsSha256() {
        val root = Files.createTempDirectory("coronary-model-package").toFile()
        val bytes = byteArrayOf(1, 4, 9, 16, 25, 36)
        try {
            File(root, "coronary-segmentation.tflite").writeBytes(bytes)
            val result = contract(sha256 = digest(bytes)).verifyArtifact(root)
            assertTrue(result is ModelVerificationResult.Verified)
            val verified = (result as ModelVerificationResult.Verified).model
            assertEquals(bytes.size.toLong(), verified.fileSizeBytes)
            assertEquals(digest(bytes), verified.verifiedSha256)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun rejectsArtifactWhoseBytesDoNotMatchManifestDigest() {
        val root = Files.createTempDirectory("coronary-model-package").toFile()
        val declaredBytes = byteArrayOf(1, 2, 3)
        try {
            File(root, "coronary-segmentation.tflite").writeBytes(byteArrayOf(1, 2, 4))
            val result = contract(sha256 = digest(declaredBytes)).verifyArtifact(root)
            assertTrue(result is ModelVerificationResult.Rejected)
            assertTrue((result as ModelVerificationResult.Rejected).reason.contains("SHA-256"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun rejectsMissingArtifactAndInvalidManifest() {
        val root = Files.createTempDirectory("coronary-model-package").toFile()
        try {
            val missing = contract().verifyArtifact(root)
            assertTrue(missing is ModelVerificationResult.Rejected)
            assertTrue((missing as ModelVerificationResult.Rejected).reason.contains("missing"))

            val invalid = contract(schemaVersion = 99).verifyArtifact(root)
            assertTrue(invalid is ModelVerificationResult.Rejected)
            assertTrue((invalid as ModelVerificationResult.Rejected).reason.contains("package"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun rejectsArtifactLargerThanConfiguredLimit() {
        val root = Files.createTempDirectory("coronary-model-package").toFile()
        val bytes = byteArrayOf(1, 2, 3, 4)
        try {
            File(root, "coronary-segmentation.tflite").writeBytes(bytes)
            val result = contract(sha256 = digest(bytes)).verifyArtifact(root, maxBytes = 3)
            assertTrue(result is ModelVerificationResult.Rejected)
            assertTrue((result as ModelVerificationResult.Rejected).reason.contains("size"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun rejectsPathTraversalAndNestedArtifactPaths() {
        val root = Files.createTempDirectory("coronary-model-package").toFile()
        try {
            listOf("../outside.tflite", "nested/model.tflite", "/tmp/model.tflite").forEach { name ->
                assertRejected { contract(artifactFileName = name).toDescriptor(root) }
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun rejectsUnsupportedSchemaAndTask() {
        val root = Files.createTempDirectory("coronary-model-package").toFile()
        try {
            assertRejected { contract(schemaVersion = 2).toDescriptor(root) }
            assertRejected { contract(taskId = "general_image_classifier").toDescriptor(root) }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun rejectsOutputLabelAndTensorMismatch() {
        val root = Files.createTempDirectory("coronary-model-package").toFile()
        try {
            assertRejected {
                contract(outputShape = listOf(1, 128, 128, 3)).toDescriptor(root)
            }
            assertRejected {
                contract(outputLabels = listOf("LAD", "LCX", "RCA", "background")).toDescriptor(root)
            }
            assertRejected {
                contract(outputLabels = listOf("background", "LAD", "LAD", "RCA")).toDescriptor(root)
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun rejectsInvalidDigestAndInputContract() {
        val root = Files.createTempDirectory("coronary-model-package").toFile()
        try {
            assertRejected { contract().copy(sha256 = "not-a-digest").toDescriptor(root) }
            assertRejected { contract().copy(inputNormalization = "IMAGENET_MEAN_STD").toDescriptor(root) }
            assertRejected { contract().copy(inputWidth = 8).toDescriptor(root) }
        } finally {
            root.deleteRecursively()
        }
    }

    private fun digest(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }

    private fun assertRejected(block: () -> Unit) {
        try {
            block()
            fail("Expected invalid model package contract to be rejected")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }
    }
}
