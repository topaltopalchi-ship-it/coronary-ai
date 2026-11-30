package com.coronaryai.imaging

import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class LocalModelPackageContractTest {
    private fun contract(
        artifactFileName: String = "coronary-segmentation.tflite",
        outputShape: List<Int> = listOf(1, 128, 128, 4),
        outputLabels: List<String> = listOf("background", "LAD", "LCX", "RCA"),
        schemaVersion: Int = 1,
        taskId: String = LocalModelPackageContract.CORONARY_SEGMENTATION_TASK
    ) = LocalModelPackageContract(
        schemaVersion = schemaVersion,
        taskId = taskId,
        modelId = "coronary-segmentation",
        version = "0.1.0",
        artifactFileName = artifactFileName,
        sha256 = "a".repeat(64),
        inputWidth = 512,
        inputHeight = 512,
        inputColorSpace = "RGB",
        inputNormalization = "RGB_FLOAT32_0_1",
        outputShape = outputShape,
        outputLabels = outputLabels,
        outputSemantics = "per-pixel logits; research only"
    )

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
    fun rejectsPathTraversalAndNestedArtifactPaths() {
        val root = Files.createTempDirectory("coronary-model-package").toFile()
        try {
            listOf("../outside.tflite", "nested/model.tflite", "/tmp/model.tflite").forEach { name ->
                try {
                    contract(artifactFileName = name).toDescriptor(root)
                    fail("Expected unsafe artifact path to be rejected: $name")
                } catch (_: IllegalArgumentException) {
                    // Expected.
                }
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
            assertRejected {
                contract().copy(sha256 = "not-a-digest").toDescriptor(root)
            }
            assertRejected {
                contract().copy(inputNormalization = "IMAGENET_MEAN_STD").toDescriptor(root)
            }
            assertRejected {
                contract().copy(inputWidth = 8).toDescriptor(root)
            }
        } finally {
            root.deleteRecursively()
        }
    }

    private fun assertRejected(block: () -> Unit) {
        try {
            block()
            fail("Expected invalid model package contract to be rejected")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }
    }
}
