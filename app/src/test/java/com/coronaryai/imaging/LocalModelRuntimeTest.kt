package com.coronaryai.imaging

import java.io.File
import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.Test

class LocalModelRuntimeTest {
    private class FakeEngine(private val values: FloatArray = floatArrayOf(0.6f, 0.3f, 0.1f)) : LocalInferenceEngine {
        var isLoaded = false
        override fun load(model: VerifiedLocalModel) { isLoaded = true }
        override fun run(input: ModelTensor): FloatArray = values
        override fun close() { isLoaded = false }
    }
    private fun hash(bytes: ByteArray) = MessageDigest.getInstance("SHA-256")
        .digest(bytes).joinToString("") { "%02x".format(it) }
    private fun descriptor(file: File, bytes: ByteArray = "model-fixture".toByteArray()) =
        LocalModelDescriptor("test-model", "1.0-test", file.absolutePath, hash(bytes), 16, 16,
            listOf("LAD", "LCX", "RCA"))
    private fun input() = ModelTensor(16, 16, FloatArray(16 * 16 * 3) { 0.5f },
        FrameProvenance("synthetic", 0, 0, "LOCAL_FILE", 16, 16, 0))

    @Test fun verifiesLoadsAndClosesLocalModel() {
        val file = File.createTempFile("coronary-model", ".bin")
        try {
            file.writeText("model-fixture")
            val engine = FakeEngine()
            val runtime = LocalModelRuntime(engine)
            assertTrue(runtime.load(descriptor(file)) is ModelVerificationResult.Verified)
            assertTrue(engine.isLoaded)
            val result = runtime.infer(input())
            assertEquals(LocalInferenceStatus.OUTPUT_AVAILABLE, result.status)
            assertEquals(0.6f, result.scores["LAD"]!!)
            assertTrue(result.researchOnly)
            assertFalse(result.clinicalInterpretationAllowed)
            runtime.close()
            assertFalse(engine.isLoaded)
        } finally { file.delete() }
    }
    @Test fun rejectsTamperedModel() {
        val file = File.createTempFile("coronary-model", ".bin")
        try {
            file.writeText("changed")
            assertTrue(LocalModelArtifactVerifier.verify(descriptor(file)) is ModelVerificationResult.Rejected)
        } finally { file.delete() }
    }
    @Test fun refusesInferenceWithoutModel() {
        val runtime = LocalModelRuntime(FakeEngine())
        assertEquals(LocalInferenceStatus.MODEL_NOT_LOADED, runtime.infer(input()).status)
        runtime.close()
    }
    @Test fun rejectsWrongInputDimensions() {
        val file = File.createTempFile("coronary-model", ".bin")
        try {
            file.writeText("model-fixture")
            val runtime = LocalModelRuntime(FakeEngine())
            assertTrue(runtime.load(descriptor(file)) is ModelVerificationResult.Verified)
            assertEquals(LocalInferenceStatus.INVALID_OUTPUT, runtime.infer(input().copy(width = 32)).status)
            runtime.close()
        } finally { file.delete() }
    }
    @Test fun rejectsInvalidModelOutput() {
        val file = File.createTempFile("coronary-model", ".bin")
        try {
            file.writeText("model-fixture")
            val runtime = LocalModelRuntime(FakeEngine(floatArrayOf(0.5f, Float.NaN, 0.2f)))
            assertTrue(runtime.load(descriptor(file)) is ModelVerificationResult.Verified)
            assertEquals(LocalInferenceStatus.INVALID_OUTPUT, runtime.infer(input()).status)
            runtime.close()
        } finally { file.delete() }
    }
}
