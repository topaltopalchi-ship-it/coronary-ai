package com.coronaryai.imaging

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.security.MessageDigest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OfflineFrameAnalysisCoordinatorInstrumentedTest {
    private class SyntheticEngine : LocalInferenceEngine {
        override fun load(model: VerifiedLocalModel) = Unit
        override fun run(input: ModelTensor): FloatArray {
            require(input.width == 16 && input.height == 16)
            require(input.rgb.size == 16 * 16 * 3)
            return floatArrayOf(
                0.1f, 0.9f, 0.0f,
                0.8f, 0.1f, 0.1f,
                0.0f, 0.2f, 0.8f,
                0.2f, 0.7f, 0.1f
            )
        }
        override fun close() = Unit
    }

    @Test fun sendsBitmapThroughSharedPreprocessorAndResearchPipeline() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val modelFile = File.createTempFile("coronary-frame-test", ".bin", context.cacheDir)
        val modelBytes = "synthetic-frame-model".toByteArray()
        val bitmap = Bitmap.createBitmap(32, 16, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.WHITE)
        }
        try {
            modelFile.writeBytes(modelBytes)
            val sha = MessageDigest.getInstance("SHA-256").digest(modelBytes)
                .joinToString("") { "%02x".format(it) }
            val descriptor = LocalModelDescriptor(
                modelId = "synthetic-frame-model",
                version = "instrumented-test",
                filePath = modelFile.absolutePath,
                sha256 = sha,
                inputWidth = 16,
                inputHeight = 16,
                outputShape = listOf(1, 2, 2, 3),
                outputSemantics = "synthetic per-pixel scores; no anatomy labels"
            )
            val pipeline = OfflineSegmentationPipeline(LocalModelRuntime(SyntheticEngine()))
            assertTrue(pipeline.loadModel(descriptor) is ModelVerificationResult.Verified)

            val coordinator = OfflineFrameAnalysisCoordinator(pipeline, 16, 16)
            val provenance = FrameProvenance(
                sourceId = "test-dicom-or-camera-frame",
                frameIndex = 4,
                timestampMillis = 850L,
                sourceKind = "LOCAL_TEST",
                originalWidth = bitmap.width,
                originalHeight = bitmap.height,
                rotationDegrees = 0
            )

            val analysis = coordinator.analyze(bitmap, provenance)
            assertEquals(LocalInferenceStatus.OUTPUT_AVAILABLE, analysis.inference.status)
            assertTrue(analysis.segmentation is SegmentationDecodeResult.Decoded)
            val mask = (analysis.segmentation as SegmentationDecodeResult.Decoded).mask
            assertEquals(2, mask.width)
            assertEquals(2, mask.height)
            assertEquals(4L, mask.provenance.frameIndex)
            assertEquals("test-dicom-or-camera-frame", mask.provenance.sourceId)
            assertTrue(analysis.researchOnly)
            assertFalse(analysis.clinicalInterpretationAllowed)
            assertFalse(bitmap.isRecycled)
            coordinator.close()
        } finally {
            bitmap.recycle()
            modelFile.delete()
        }
    }
}
