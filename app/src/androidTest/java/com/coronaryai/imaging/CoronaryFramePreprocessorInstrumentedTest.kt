package com.coronaryai.imaging

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CoronaryFramePreprocessorInstrumentedTest {
    private fun provenance(width: Int, height: Int) = FrameProvenance(
        sourceId = "local-test-frame",
        frameIndex = 7,
        timestampMillis = 1250L,
        sourceKind = "DICOM_TEST",
        originalWidth = width,
        originalHeight = height,
        rotationDegrees = 0
    )

    @Test fun preservesAspectRatioAndAddsBlackLetterbox() {
        val source = Bitmap.createBitmap(8, 16, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.RED)
        }
        try {
            val tensor = CoronaryFramePreprocessor.prepare(source, 16, 16, provenance(8, 16))
            assertEquals(16, tensor.width)
            assertEquals(16, tensor.height)
            assertEquals(16 * 16 * 3, tensor.rgb.size)
            assertEquals(0f, tensor.rgb[0], 0.0001f)
            assertEquals(0f, tensor.rgb[1], 0.0001f)
            assertEquals(0f, tensor.rgb[2], 0.0001f)
            val center = (8 * 16 + 8) * 3
            assertEquals(1f, tensor.rgb[center], 0.0001f)
            assertEquals(0f, tensor.rgb[center + 1], 0.0001f)
            assertEquals(0f, tensor.rgb[center + 2], 0.0001f)
            assertEquals(7L, tensor.provenance.frameIndex)
            assertFalse(source.isRecycled)
        } finally {
            source.recycle()
        }
    }

    @Test fun rejectsRecycledBitmapAndOversizedInput() {
        val recycled = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        recycled.recycle()
        try {
            CoronaryFramePreprocessor.prepare(recycled, 16, 16, provenance(16, 16))
            fail("Expected recycled bitmap rejection")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }

        val source = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        try {
            try {
                CoronaryFramePreprocessor.prepare(source, 2048, 2048, provenance(16, 16))
                fail("Expected model input pixel cap rejection")
            } catch (_: IllegalArgumentException) {
                // Expected.
            }
        } finally {
            source.recycle()
        }
    }
}
