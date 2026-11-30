package com.coronaryai.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.ByteArrayInputStream

class DicomXaStreamMetadataReaderTest {
    @Test
    fun readsPart10MetadataAndStopsAtPixelDataWithoutReadingPayload() {
        val bytes = part10(
            element(0x0028, 0x0008, "IS", "2"),
            element(0x0028, 0x0010, "US", us(64)),
            element(0x0028, 0x0011, "US", us(80)),
            element(0x0028, 0x0002, "US", us(1)),
            element(0x0028, 0x0004, "CS", "MONOCHROME2"),
            element(0x0028, 0x0100, "US", us(8)),
            element(0x0028, 0x0101, "US", us(8)),
            element(0x0028, 0x0103, "US", us(0)),
            element(0x7fe0, 0x0010, "OB", byteArrayOf(1, 2, 3, 4))
        )
        val result = DicomXaStreamMetadataReader.read(ByteArrayInputStream(bytes))
        assertTrue(result.supported)
        assertTrue(result.stoppedAtPixelData)
        assertEquals(2, result.metadata?.numberOfFrames)
        assertEquals(64, result.metadata?.rows)
        assertEquals(80, result.metadata?.columns)
        assertEquals(4L, result.pixelDataLocation?.declaredLength)
        assertNotNull(result.pixelDataLocation)
    }

    @Test
    fun skipsLargeUnknownDefinedLengthValueWithoutBufferingIt() {
        val largeValue = ByteArray(1024 * 1024 + 128) { 7 }
        val bytes = part10(
            element(0x7777, 0x0010, "OB", largeValue),
            element(0x0028, 0x0010, "US", us(10)),
            element(0x0028, 0x0011, "US", us(10)),
            element(0x0028, 0x0002, "US", us(1)),
            element(0x0028, 0x0004, "CS", "MONOCHROME2"),
            element(0x0028, 0x0100, "US", us(8)),
            element(0x0028, 0x0101, "US", us(8)),
            element(0x0028, 0x0103, "US", us(0)),
            element(0x7fe0, 0x0010, "OB", byteArrayOf(1, 2))
        )
        val result = DicomXaStreamMetadataReader.read(ByteArrayInputStream(bytes))
        assertTrue(result.supported)
        assertTrue(result.stoppedAtPixelData)
        assertEquals(10, result.metadata?.rows)
    }

    private fun part10(vararg datasetElements: ByteArray): ByteArray {
        val prefix = ByteArray(128) + byteArrayOf(68, 73, 67, 77)
        return prefix + element(0x0002, 0x0010, "UI", "1.2.840.10008.1.2.1") +
            datasetElements.fold(ByteArray(0)) { acc, item -> acc + item }
    }

    private fun element(group: Int, element: Int, vr: String, text: String): ByteArray {
        var value = text.toByteArray(Charsets.US_ASCII)
        if (value.size % 2 != 0) value += if (vr == "UI") 0.toByte() else 32.toByte()
        return element(group, element, vr, value)
    }

    private fun element(group: Int, element: Int, vr: String, value: ByteArray): ByteArray {
        val longVr = vr in setOf("OB", "OD", "OF", "OL", "OV", "OW", "SQ", "UC", "UR", "UT", "UN")
        val header = ByteArray(if (longVr) 12 else 8)
        put16(header, 0, group)
        put16(header, 2, element)
        header[4] = vr[0].code.toByte()
        header[5] = vr[1].code.toByte()
        if (longVr) put32(header, 8, value.size.toLong()) else put16(header, 6, value.size)
        return header + value
    }

    private fun us(value: Int) = byteArrayOf((value and 0xff).toByte(), (value ushr 8).toByte())

    private fun put16(bytes: ByteArray, offset: Int, value: Int) {
        bytes[offset] = (value and 0xff).toByte()
        bytes[offset + 1] = ((value ushr 8) and 0xff).toByte()
    }

    private fun put32(bytes: ByteArray, offset: Int, value: Long) {
        put16(bytes, offset, value.toInt() and 0xffff)
        put16(bytes, offset + 2, (value ushr 16).toInt() and 0xffff)
    }
}
