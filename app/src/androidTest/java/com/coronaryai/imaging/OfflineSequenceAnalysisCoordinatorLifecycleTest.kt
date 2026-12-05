package com.coronaryai.imaging

import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OfflineSequenceAnalysisCoordinatorLifecycleTest {

    @Test
    fun closeDefersDisposalUntilActiveAnalysisExitsAndRejectsNewWork() {
        val disposalCount = AtomicInteger(0)
        val enteredAnalysis = CountDownLatch(1)
        val releaseAnalysis = CountDownLatch(1)
        val disposed = CountDownLatch(1)

        val runtime = LocalModelRuntime(object : LocalInferenceEngine {
            override fun load(model: VerifiedLocalModel) = error("No model load expected")
            override fun run(input: ModelTensor): FloatArray = error("No inference expected")
            override fun close() = Unit
        })
        val frameCoordinator = OfflineFrameAnalysisCoordinator(
            pipeline = OfflineSegmentationPipeline(runtime),
            inputWidth = 16,
            inputHeight = 16
        )
        val coordinator = OfflineSequenceAnalysisCoordinator(
            frameCoordinator = frameCoordinator,
            disposeFrameCoordinator = {
                disposalCount.incrementAndGet()
                disposed.countDown()
            }
        )
        val bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        val input = SequenceFrameInput(
            bitmap = bitmap,
            provenance = FrameProvenance(
                sourceId = "lifecycle-test",
                frameIndex = 0L,
                timestampMillis = 0L,
                sourceKind = "TEST",
                originalWidth = 16,
                originalHeight = 16,
                rotationDegrees = 0
            )
        )
        val executor = Executors.newSingleThreadExecutor()

        try {
            val analysis = executor.submit {
                coordinator.analyze(listOf(input)) {
                    enteredAnalysis.countDown()
                    check(releaseAnalysis.await(5, TimeUnit.SECONDS))
                    throw CancellationException("Test cancellation")
                }
            }

            assertTrue("Analysis did not enter its guarded section", enteredAnalysis.await(5, TimeUnit.SECONDS))

            coordinator.close()
            assertFalse(
                "Disposal must wait until the active analysis releases its lease",
                disposed.await(100, TimeUnit.MILLISECONDS)
            )
            assertThrows(IllegalStateException::class.java) {
                coordinator.analyze(emptyList())
            }

            releaseAnalysis.countDown()
            try {
                analysis.get(5, TimeUnit.SECONDS)
            } catch (_: java.util.concurrent.ExecutionException) {
                // The deliberate cancellation is expected.
            }
            assertTrue("Deferred disposal did not run", disposed.await(5, TimeUnit.SECONDS))
            coordinator.close()
            assertEquals("Disposal must be idempotent", 1, disposalCount.get())
        } finally {
            releaseAnalysis.countDown()
            executor.shutdownNow()
            if (!bitmap.isRecycled) bitmap.recycle()
            coordinator.close()
        }
    }
    @Test
    fun idleCloseDisposesExactlyOnceAndRejectsFutureAnalysis() {
        val disposalCount = AtomicInteger(0)
        val runtime = LocalModelRuntime(object : LocalInferenceEngine {
            override fun load(model: VerifiedLocalModel) = error("No model load expected")
            override fun run(input: ModelTensor): FloatArray = error("No inference expected")
            override fun close() = Unit
        })
        val frameCoordinator = OfflineFrameAnalysisCoordinator(
            pipeline = OfflineSegmentationPipeline(runtime),
            inputWidth = 16,
            inputHeight = 16
        )
        val coordinator = OfflineSequenceAnalysisCoordinator(
            frameCoordinator = frameCoordinator,
            disposeFrameCoordinator = { disposalCount.incrementAndGet() }
        )

        coordinator.close()
        coordinator.close()

        assertEquals("Idle close must dispose exactly once", 1, disposalCount.get())
        assertThrows(IllegalStateException::class.java) {
            coordinator.analyze(emptyList())
        }
    }

}
