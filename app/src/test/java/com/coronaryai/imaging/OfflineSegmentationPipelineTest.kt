package com.coronaryai.imaging

import java.io.File
import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.Test

class OfflineSegmentationPipelineTest {
    private class SegmentationEngine : LocalInferenceEngine {
        override fun load(model: VerifiedLocalModel) = Unit
        override fun run(input: ModelTensor): FloatArray = floatArrayOf(
            0.1f, 0.9f, 0.0f,
            0.8f, 0.1f, 0.1f,
            0.0f, 0.2f, 0.8f,
            0.2f, 0.7f, 0.1f
        )
        override fun close() = Unit
    }

    @Test
    fun selectsVesselSkeletonByValidatedManifestLabel() {
        val file = File.createTempFile("coronary-labeled", ".tflite")
        try {
            val bytes = "synthetic-labeled-model".toByteArray()
            file.writeBytes(bytes)
            val sha = MessageDigest.getInstance("SHA-256").digest(bytes)
                .joinToString("") { "%02x".format(it) }
            val descriptor = LocalModelDescriptor(
                modelId = "synthetic-labeled-mask",
                version = "test-only",
                filePath = file.absolutePath,
                sha256 = sha,
                inputWidth = 16,
                inputHeight = 16,
                outputShape = listOf(1, 2, 2, 4),
                outputSemantics = "synthetic test scores; no clinical interpretation",
                outputLabels = listOf("BACKGROUND", "LAD", "LCX", "RCA")
            )
            val engine = object : LocalInferenceEngine {
                override fun load(model: VerifiedLocalModel) = Unit
                override fun run(input: ModelTensor): FloatArray = floatArrayOf(
                    0.1f, 0.9f, 0.0f, 0.0f,
                    0.8f, 0.1f, 0.1f, 0.0f,
                    0.0f, 0.1f, 0.8f, 0.1f,
                    0.1f, 0.9f, 0.0f, 0.0f
                )
                override fun close() = Unit
            }
            val pipeline = OfflineSegmentationPipeline(LocalModelRuntime(engine))
            assertTrue(pipeline.loadModel(descriptor) is ModelVerificationResult.Verified)
            val input = ModelTensor(
                16, 16, FloatArray(16 * 16 * 3) { 0.25f },
                FrameProvenance("synthetic", 0, null, "LOCAL_TEST", 640, 480, 0)
            )

            val output = pipeline.analyze(
                input,
                minimumForegroundPixels = 1,
                targetVesselLabel = CoronaryVesselLabel.LAD
            )

            assertEquals(1, output.anatomyChannelByLabel[CoronaryVesselLabel.LAD])
            assertEquals(2, output.anatomyChannelByLabel[CoronaryVesselLabel.LCX])
            assertEquals(3, output.anatomyChannelByLabel[CoronaryVesselLabel.RCA])
            assertTrue(output.skeletonization is SkeletonizationResult.Extracted)
            assertTrue(output.researchOnly)
            assertFalse(output.clinicalInterpretationAllowed)
            pipeline.close()
        } finally {
            file.delete()
        }
    }

    @Test
    fun runsVerifiedLocalModelAndReturnsNonClinicalSpatialMask() {
        val file = File.createTempFile("coronary-offline", ".tflite")
        try {
            val bytes = "synthetic-model-fixture".toByteArray()
            file.writeBytes(bytes)
            val sha = MessageDigest.getInstance("SHA-256").digest(bytes)
                .joinToString("") { "%02x".format(it) }
            val descriptor = LocalModelDescriptor(
                modelId = "synthetic-mask",
                version = "test-only",
                filePath = file.absolutePath,
                sha256 = sha,
                inputWidth = 16,
                inputHeight = 16,
                outputShape = listOf(1, 2, 2, 3),
                outputSemantics = "synthetic test scores; no anatomy labels"
            )
            val pipeline = OfflineSegmentationPipeline(
                LocalModelRuntime(SegmentationEngine())
            )
            assertTrue(pipeline.loadModel(descriptor) is ModelVerificationResult.Verified)
            val input = ModelTensor(
                16,
                16,
                FloatArray(16 * 16 * 3) { 0.25f },
                FrameProvenance("synthetic", 3, 600, "LOCAL_TEST", 640, 480, 0)
            )
            val output = pipeline.analyze(input)
            assertEquals(LocalInferenceStatus.OUTPUT_AVAILABLE, output.inference.status)
            assertTrue(output.segmentation is SegmentationDecodeResult.Decoded)
            val mask = (output.segmentation as SegmentationDecodeResult.Decoded).mask
            assertArrayEquals(intArrayOf(1, 0, 2, 1), mask.classIndexByPixel)
            assertTrue(output.researchOnly)
            assertFalse(output.clinicalInterpretationAllowed)
            val skeletonized = pipeline.analyze(input, targetClassIndex = 1, minimumForegroundPixels = 1)
            assertTrue(skeletonized.skeletonization is SkeletonizationResult.Extracted)
            pipeline.close()
        } finally {
            file.delete()
        }
    }
}
