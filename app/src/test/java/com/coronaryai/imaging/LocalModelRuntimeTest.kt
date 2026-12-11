package com.coronaryai.imaging

import java.io.File
import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.Test

class LocalModelRuntimeTest {
    private class FakeEngine(
        private val values: FloatArray = floatArrayOf(0.6f, 0.3f, 0.1f)
    ) : LocalInferenceEngine {
        var isLoaded = false
        override fun load(model: VerifiedLocalModel) {
            isLoaded = true
        }
        override fun run(input: ModelTensor): FloatArray = values
        override fun close() {
            isLoaded = false
        }
    }

    private fun hash(bytes: ByteArray) = MessageDigest.getInstance("SHA-256")
        .digest(bytes).joinToString("") { "%02x".format(it) }

    private fun descriptor(
        file: File,
        bytes: ByteArray = "model-fixture".toByteArray(),
        outputShape: List<Int> = listOf(1, 1, 1, 3),
        semantics: String = "raw class logits; no clinical interpretation",
        outputLabels: List<String> = emptyList()
    ) = LocalModelDescriptor(
        modelId = "test-model",
        version = "1.0-test",
        filePath = file.absolutePath,
        sha256 = hash(bytes),
        inputWidth = 16,
        inputHeight = 16,
        outputShape = outputShape,
        outputSemantics = semantics,
        outputLabels = outputLabels
    )

    private fun input() = ModelTensor(
        16, 16, FloatArray(16 * 16 * 3) { 0.5f },
        FrameProvenance("synthetic", 0, 0, "LOCAL_FILE", 16, 16, 0)
    )

    @Test
    fun verifiesLoadsAndClosesLocalModel() {
        val file = File.createTempFile("coronary-model", ".bin")
        try {
            file.writeText("model-fixture")
            val engine = FakeEngine()
            val runtime = LocalModelRuntime(engine)
            assertTrue(runtime.load(descriptor(file)) is ModelVerificationResult.Verified)
            assertTrue(engine.isLoaded)
            val result = runtime.infer(input())
            assertEquals(LocalInferenceStatus.OUTPUT_AVAILABLE, result.status)
            assertEquals(listOf(1, 1, 1, 3), result.outputShape)
            assertArrayEquals(floatArrayOf(0.6f, 0.3f, 0.1f), result.outputTensor, 0.0001f)
            assertTrue(result.researchOnly)
            assertFalse(result.clinicalInterpretationAllowed)
            runtime.close()
            assertFalse(engine.isLoaded)
        } finally {
            file.delete()
        }
    }

    @Test
    fun supportsSpatialSegmentationTensorWithoutFlatteningItsContract() {
        val file = File.createTempFile("coronary-model", ".bin")
        try {
            file.writeText("model-fixture")
            val segmentationValues = FloatArray(1 * 16 * 16 * 4) { index ->
                (index % 4) / 3f
            }
            val runtime = LocalModelRuntime(FakeEngine(segmentationValues))
            val shape = listOf(1, 16, 16, 4)
            assertTrue(
                runtime.load(
                    descriptor(
                        file,
                        outputShape = shape,
                        semantics = "per-pixel four-channel segmentation scores"
                    )
                ) is ModelVerificationResult.Verified
            )
            val result = runtime.infer(input())
            assertEquals(LocalInferenceStatus.OUTPUT_AVAILABLE, result.status)
            assertEquals(shape, result.outputShape)
            assertEquals(1024, result.outputTensor.size)
            assertEquals(segmentationValues[511], result.outputTensor[511], 0.0001f)
            runtime.close()
        } finally {
            file.delete()
        }
    }

    @Test
    fun pipelineExposesOnlyValidatedAnatomyChannelIndices() {
        val file = File.createTempFile("coronary-model", ".bin")
        try {
            file.writeText("model-fixture")
            val shape = listOf(1, 16, 16, 4)
            val labels = listOf("BACKGROUND", "LAD", "LCX", "RCA")
            val runtime = LocalModelRuntime(FakeEngine(FloatArray(16 * 16 * 4) { 0.25f }))
            val pipeline = OfflineSegmentationPipeline(runtime)
            val loaded = pipeline.loadModel(
                descriptor(
                    file,
                    outputShape = shape,
                    semantics = "per-pixel segmentation scores",
                    outputLabels = labels
                )
            )
            assertTrue(loaded is ModelVerificationResult.Verified)

            val analysis = pipeline.analyze(input())
            assertEquals(1, analysis.anatomyChannelByLabel[CoronaryVesselLabel.LAD])
            assertEquals(2, analysis.anatomyChannelByLabel[CoronaryVesselLabel.LCX])
            assertEquals(3, analysis.anatomyChannelByLabel[CoronaryVesselLabel.RCA])
            assertTrue(analysis.researchOnly)
            assertFalse(analysis.clinicalInterpretationAllowed)
            pipeline.close()
        } finally {
            file.delete()
        }
    }

    @Test
    fun preservesFiniteRawLogitsForModelSpecificPostProcessing() {
        val file = File.createTempFile("coronary-model", ".bin")
        try {
            file.writeText("model-fixture")
            val runtime = LocalModelRuntime(
                FakeEngine(floatArrayOf(-2.0f, 0.5f, 4.0f))
            )
            assertTrue(runtime.load(descriptor(file)) is ModelVerificationResult.Verified)
            val result = runtime.infer(input())
            assertEquals(LocalInferenceStatus.OUTPUT_AVAILABLE, result.status)
            assertArrayEquals(floatArrayOf(-2.0f, 0.5f, 4.0f), result.outputTensor, 0.0001f)
            runtime.close()
        } finally {
            file.delete()
        }
    }

    @Test
    fun rejectsTamperedModel() {
        val file = File.createTempFile("coronary-model", ".bin")
        try {
            file.writeText("changed")
            assertTrue(
                LocalModelArtifactVerifier.verify(descriptor(file)) is
                    ModelVerificationResult.Rejected
            )
        } finally {
            file.delete()
        }
    }

    @Test
    fun refusesInferenceWithoutModel() {
        val runtime = LocalModelRuntime(FakeEngine())
        assertEquals(LocalInferenceStatus.MODEL_NOT_LOADED, runtime.infer(input()).status)
        runtime.close()
    }

    @Test
    fun rejectsWrongInputDimensions() {
        val file = File.createTempFile("coronary-model", ".bin")
        try {
            file.writeText("model-fixture")
            val runtime = LocalModelRuntime(FakeEngine())
            assertTrue(runtime.load(descriptor(file)) is ModelVerificationResult.Verified)
            assertEquals(
                LocalInferenceStatus.INVALID_OUTPUT,
                runtime.infer(input().copy(width = 32)).status
            )
            runtime.close()
        } finally {
            file.delete()
        }
    }

    @Test
    fun rejectsOutputThatDoesNotMatchDeclaredShape() {
        val file = File.createTempFile("coronary-model", ".bin")
        try {
            file.writeText("model-fixture")
            val runtime = LocalModelRuntime(
                FakeEngine(floatArrayOf(0.5f, 0.2f))
            )
            assertTrue(runtime.load(descriptor(file)) is ModelVerificationResult.Verified)
            assertEquals(
                LocalInferenceStatus.INVALID_OUTPUT,
                runtime.infer(input()).status
            )
            runtime.close()
        } finally {
            file.delete()
        }
    }

    @Test
    fun rejectsNonFiniteModelOutput() {
        val file = File.createTempFile("coronary-model", ".bin")
        try {
            file.writeText("model-fixture")
            val runtime = LocalModelRuntime(
                FakeEngine(floatArrayOf(0.5f, Float.NaN, 0.2f))
            )
            assertTrue(runtime.load(descriptor(file)) is ModelVerificationResult.Verified)
            assertEquals(
                LocalInferenceStatus.INVALID_OUTPUT,
                runtime.infer(input()).status
            )
            runtime.close()
        } finally {
            file.delete()
        }
    }

    @Test
    fun rejectsExcessiveOutputShape() {
        try {
            LocalModelDescriptor(
                modelId = "large-output",
                version = "1",
                filePath = "/unused",
                sha256 = "0".repeat(64),
                inputWidth = 16,
                inputHeight = 16,
                outputShape = listOf(1, 2048, 2048, 8),
                outputSemantics = "oversized fixture"
            )
            fail("Expected output element limit rejection")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }
    }
}
