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
    fun usesExplicitCoronaryClassRolesOnlyForMatchingModelVersion() {
        val file = File.createTempFile("coronary-spec-model", ".tflite")
        try {
            val bytes = "synthetic-model-fixture".toByteArray()
            file.writeBytes(bytes)
            val sha = MessageDigest.getInstance("SHA-256").digest(bytes)
                .joinToString("") { "%02x".format(it) }
            val pipeline = OfflineSegmentationPipeline(
                LocalModelRuntime(SegmentationEngine())
            )
            val descriptor = LocalModelDescriptor(
                modelId = "synthetic-mask",
                version = "test-only",
                filePath = file.absolutePath,
                sha256 = sha,
                inputWidth = 16,
                inputHeight = 16,
                outputShape = listOf(1, 2, 2, 3),
                outputSemantics = "synthetic test scores"
            )
            assertTrue(pipeline.loadModel(descriptor) is ModelVerificationResult.Verified)
            val input = ModelTensor(
                16, 16, FloatArray(16 * 16 * 3) { 0.25f },
                FrameProvenance(
                    "synthetic", 3, 600, "LOCAL_TEST", 2, 2, 0,
                    preprocessingTransform = FrameCoordinateTransform(
                        2, 2, 16, 16, 16, 16, 0, 0
                    )
                )
            )
            val validSpec = CoronarySegmentationSpec.create(
                "synthetic-mask", "test-only", 3,
                listOf(
                    CoronarySegmentationClassBinding(0, CoronarySegmentationRole.BACKGROUND, "background"),
                    CoronarySegmentationClassBinding(1, CoronarySegmentationRole.VESSEL_LUMEN, "vessel_lumen"),
                    CoronarySegmentationClassBinding(2, CoronarySegmentationRole.LESION_REGION, "lesion_region")
                )
            ) as CoronarySegmentationSpecResult.Accepted

            val accepted = pipeline.analyze(input, validSpec.spec, minimumForegroundPixels = 1)
            assertTrue(accepted.segmentation is SegmentationDecodeResult.Decoded)
            assertEquals(
                1,
                (accepted.segmentation as SegmentationDecodeResult.Decoded).mask.classAt(0, 0)
            )
            assertNotNull(accepted.sourceFrameMask)
            assertEquals(2, accepted.sourceFrameMask!!.width)
            assertNull(accepted.originalImageMask)
            assertNotNull(accepted.skeletonization)
            assertTrue(accepted.researchOnly)
            assertFalse(accepted.clinicalInterpretationAllowed)

            val wrongVersion = CoronarySegmentationSpec.create(
                "synthetic-mask", "different-version", 3,
                validSpec.spec.bindings
            ) as CoronarySegmentationSpecResult.Accepted
            val rejected = pipeline.analyze(input, wrongVersion.spec)
            assertTrue(rejected.segmentation is SegmentationDecodeResult.Rejected)
            assertNull(rejected.sourceFrameMask)
            assertNull(rejected.skeletonization)
            pipeline.close()
        } finally {
            file.delete()
        }
    }

    @Test
    fun rejectsSemanticSpecWithWrongClassCountBeforeSkeletonization() {
        val file = File.createTempFile("coronary-spec-count", ".tflite")
        try {
            val bytes = "synthetic-model-fixture".toByteArray()
            file.writeBytes(bytes)
            val sha = MessageDigest.getInstance("SHA-256").digest(bytes)
                .joinToString("") { "%02x".format(it) }
            val pipeline = OfflineSegmentationPipeline(
                LocalModelRuntime(SegmentationEngine())
            )
            assertTrue(
                pipeline.loadModel(
                    LocalModelDescriptor(
                        "synthetic-mask", "test-only", file.absolutePath, sha,
                        16, 16, listOf(1, 2, 2, 3), "synthetic scores"
                    )
                ) is ModelVerificationResult.Verified
            )
            val input = ModelTensor(
                16, 16, FloatArray(16 * 16 * 3) { 0.25f },
                FrameProvenance(
                    "synthetic", 4, 800, "LOCAL_TEST", 2, 2, 0,
                    preprocessingTransform = FrameCoordinateTransform(
                        2, 2, 16, 16, 16, 16, 0, 0
                    )
                )
            )
            val wrongClassCount = CoronarySegmentationSpec.create(
                "synthetic-mask", "test-only", 4,
                listOf(
                    CoronarySegmentationClassBinding(0, CoronarySegmentationRole.BACKGROUND, "background"),
                    CoronarySegmentationClassBinding(1, CoronarySegmentationRole.VESSEL_LUMEN, "vessel_lumen")
                )
            ) as CoronarySegmentationSpecResult.Accepted
            val result = pipeline.analyze(input, wrongClassCount.spec)
            assertTrue(result.segmentation is SegmentationDecodeResult.Rejected)
            assertNull(result.skeletonization)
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
                FrameProvenance(
                    "synthetic", 3, 600, "LOCAL_TEST", 2, 2, 0,
                    preprocessingTransform = FrameCoordinateTransform(
                        2, 2, 16, 16, 16, 16, 0, 0
                    ),
                    sourceImageTransform = SourceImageCoordinateTransform(
                        sourceImageWidth = 4,
                        sourceImageHeight = 4,
                        decodedFrameWidth = 2,
                        decodedFrameHeight = 2
                    )
                )
            )
            val output = pipeline.analyze(input)
            assertEquals(LocalInferenceStatus.OUTPUT_AVAILABLE, output.inference.status)
            assertTrue(output.segmentation is SegmentationDecodeResult.Decoded)
            val mask = (output.segmentation as SegmentationDecodeResult.Decoded).mask
            assertArrayEquals(intArrayOf(1, 0, 2, 1), mask.classIndexByPixel)
            assertNotNull(output.sourceFrameMask)
            assertArrayEquals(intArrayOf(1, 0, 2, 1), output.sourceFrameMask!!.classIndexByPixel)
            assertNotNull(output.originalImageMask)
            assertEquals(4, output.originalImageMask!!.width)
            assertEquals(4, output.originalImageMask!!.height)
            assertArrayEquals(
                intArrayOf(1, 1, 0, 0, 1, 1, 0, 0, 2, 2, 1, 1, 2, 2, 1, 1),
                output.originalImageMask!!.classIndexByPixel
            )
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
