package com.coronaryai.learning

import android.graphics.BitmapFactory
import androidx.test.core.app.ApplicationProvider
import android.content.Context
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GrayscalePngWriterInstrumentedTest {
    @Test
    fun writesSingleChannelPngWithExactTrainingClassValues() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val file = File(context.cacheDir, "coronary-mask-grayscale-test.png")
        val expected = byteArrayOf(
            0, 0, 1, 1,
            0, 2, 2, 1,
            0, 0, 2, 0
        )
        try {
            GrayscalePngWriter.write(file, 4, 3, expected)
            val bytes = file.readBytes()
            assertTrue(bytes.size > 33)
            assertEquals(8, bytes[24].toInt()) // bit depth
            assertEquals(0, bytes[25].toInt()) // PNG color type 0 = grayscale
            val bitmap = BitmapFactory.decodeFile(file.absolutePath)
                ?: throw AssertionError("PNG could not be decoded")
            try {
                assertEquals(4, bitmap.width)
                assertEquals(3, bitmap.height)
                val actual = ByteArray(12)
                for (y in 0 until 3) {
                    for (x in 0 until 4) {
                        val color = bitmap.getPixel(x, y)
                        actual[y * 4 + x] = ((color shr 16) and 0xff).toByte()
                    }
                }
                assertTrue(expected.contentEquals(actual))
            } finally {
                bitmap.recycle()
            }
        } finally {
            file.delete()
        }
    }

    @Test
    fun rejectsMismatchedRawMaskDimensions() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val file = File(context.cacheDir, "coronary-mask-invalid-test.png")
        try {
            var rejected = false
            try {
                GrayscalePngWriter.write(file, 4, 3, ByteArray(11))
            } catch (_: IllegalArgumentException) {
                rejected = true
            }
            assertTrue(rejected)
            assertTrue(!file.exists())
        } finally {
            file.delete()
        }
    }
}
