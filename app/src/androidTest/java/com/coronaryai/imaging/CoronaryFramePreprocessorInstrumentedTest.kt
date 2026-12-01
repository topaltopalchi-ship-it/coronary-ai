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
            val transform = tensor.provenance.preprocessingTransform
            assertNotNull(transform)
            assertEquals(8, transform!!.sourceWidth)
            assertEquals(16, transform.sourceHeight)
            assertEquals(4, transform.paddingLeft)
            assertEquals(0, transform.paddingTop)
            assertEquals(8, transform.scaledContentWidth)
            assertEquals(16, transform.scaledContentHeight)

            val maskPixels = IntArray(16 * 16)
            for (y in 0 until 16) for (x in 4..11) maskPixels[y * 16 + x] = 1
            val sourceMask = SpatialSegmentationMask(
                width = 16,
                height = 16,
                classCount = 2,
                classIndexByPixel = maskPixels,
                provenance = tensor.provenance
            ).projectToSourceFrame()
            assertNotNull(sourceMask)
            assertEquals(8, sourceMask!!.width)
            assertEquals(16, sourceMask.height)
            assertArrayEquals(IntArray(8 * 16) { 1 }, sourceMask.classIndexByPixel)
            assertFalse(source.isRecycled)
        } finally {
            source.recycle()
        }
    }

    @Test fun rejectsProvenanceDimensionsThatDoNotMatchBitmapCoordinates() {
        val source = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        try {
            try {
                CoronaryFramePreprocessor.prepare(source, 16, 16, provenance(8, 16))
                fail("Expected mismatched provenance geometry rejection")
            } catch (_: IllegalArgumentException) {
                // Expected: calibration and masks must share the bitmap coordinate system.
            }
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
