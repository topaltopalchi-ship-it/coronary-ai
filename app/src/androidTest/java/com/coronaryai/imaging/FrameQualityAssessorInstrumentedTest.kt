package com.coronaryai.imaging

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FrameQualityAssessorInstrumentedTest {
    private fun provenance(width: Int, height: Int) = FrameProvenance(
        "quality-test", 0, 0L, "LOCAL_TEST", width, height, 0
    )

    @Test fun flagsUniformFrameAsLowContrastAndPotentiallyBlurred() {
        val bitmap = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.GRAY)
        }
        try {
            val result = FrameQualityAssessor().assess(bitmap, provenance(96, 96))
            assertTrue(FrameQualityIssue.LOW_CONTRAST in result.issues)
            assertTrue(FrameQualityIssue.POSSIBLE_BLUR in result.issues)
            assertTrue(!result.usableForReview)
            assertTrue(result.researchOnly)
        } finally {
            bitmap.recycle()
        }
    }

    @Test fun marksVeryDarkFrameAsUnusable() {
        val bitmap = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.BLACK)
        }
        try {
            val result = FrameQualityAssessor().assess(bitmap, provenance(96, 96))
            assertTrue(FrameQualityIssue.TOO_DARK in result.issues)
            assertTrue(!result.usableForReview)
        } finally {
            bitmap.recycle()
        }
    }

    @Test fun flagsInterframeMotionWithoutAutomaticallyRejectingFrame() {
        val previous = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(128, 128, 128))
        }
        val current = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888).apply {
            val pixels = IntArray(96 * 96) { index ->
                val x = index % 96
                val y = index / 96
                if ((x + y) % 2 == 0) Color.rgb(20, 20, 20)
                else Color.rgb(236, 236, 236)
            }
            setPixels(pixels, 0, 96, 0, 0, 96, 96)
        }
        try {
            val result = FrameQualityAssessor().assess(
                current, provenance(96, 96), previousFrame = previous
            )
            assertTrue(FrameQualityIssue.HIGH_INTERFRAME_MOTION in result.issues)
            assertTrue(result.usableForReview)
        } finally {
            previous.recycle()
            current.recycle()
        }
    }
}
