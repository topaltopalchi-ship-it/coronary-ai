package com.coronaryai.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class DicomXaMetadataReaderTest {
    @Test
    fun readsSelectedMultiFrameXaMetadataAndStopsBeforePixelData() {
        val bytes = dataset(
            element(0x0028, 0x0008, "IS", "3"),
            element(0x0028, 0x0010, "US", us(512)),
            element(0x0028, 0x0011, "US", us(512)),
            element(0x0028, 0x0002, "US", us(1)),
            element(0x0028, 0x0004, "CS", "MONOCHROME2"),
            element(0x0028, 0x0100, "US", us(16)),
            element(0x0028, 0x0101, "US", us(12)),
            element(0x0028, 0x0103, "US", us(0)),
            element(0x0018, 0x1063, "DS", "33.3"),
            element(0x0018, 0x1065, "DS", "0\\33.3\\33.3"),
            element(0x0028, 0x0009, "AT", byteArrayOf(0x18, 0x00, 0x65, 0x10)),
            element(0x0028, 0x0030, "DS", "0.2\\0.2"),
            element(0x0018, 0x1510, "DS", "25.0"),
            element(0x0018, 0x1511, "DS", "-10.0"),
            element(0x7fe0, 0x0010, "OW", byteArrayOf(1, 2, 3, 4))
        )
        val result = DicomXaMetadataReader.read(bytes, 0, "1.2.840.10008.1.2.1")
        assertTrue(result.supported)
        assertTrue(result.stoppedAtPixelData)
        val metadata = result.metadata
        assertNotNull(metadata)
        assertEquals(3, metadata!!.numberOfFrames)
        assertEquals(512, metadata.rows)
        assertEquals(512, metadata.columns)
        assertEquals(listOf(0.0, 33.3, 33.3), metadata.frameTimeVectorMs)
        assertEquals(0.2, metadata.pixelSpacingRowMm!!, 0.0001)
        assertEquals(25.0, metadata.primaryAngleDegrees!!, 0.0001)
        assertEquals(listOf(0x00181065), metadata.frameIncrementPointer)
        assertEquals(4L, result.pixelDataLocation?.declaredLength)
        assertEquals("OW", result.pixelDataLocation?.valueRepresentation)
        assertFalse(result.pixelDataLocation?.undefinedLength ?: true)
    }

    @Test
    fun derivesFrameTimestampsFromFrameTimeVectorAndConstantFrameTime() {
        val vectorMetadata = DicomCineMetadata(
            transferSyntaxUid = "1.2.840.10008.1.2.1",
            numberOfFrames = 3,
            rows = 10,
            columns = 10,
            samplesPerPixel = 1,
            photometricInterpretation = "MONOCHROME2",
            bitsAllocated = 8,
            bitsStored = 8,
            pixelRepresentation = 0,
            frameTimeMs = 40.0,
            frameTimeVectorMs = listOf(0.0, 33.3, 40.0),
            frameIncrementPointer = emptyList(),
            pixelSpacingRowMm = null,
            pixelSpacingColumnMm = null,
            primaryAngleDegrees = 20.0,
            secondaryAngleDegrees = -5.0,
            acquisitionDateTime = null
        )
        assertEquals(0L, vectorMetadata.frameTimestampMillis(0))
        assertEquals(33L, vectorMetadata.frameTimestampMillis(1))
        assertEquals(73L, vectorMetadata.frameTimestampMillis(2))
        assertEquals(null, vectorMetadata.frameTimestampMillis(3))

        val constantMetadata = vectorMetadata.copy(frameTimeVectorMs = emptyList())
        assertEquals(80L, constantMetadata.frameTimestampMillis(2))
    }

    @Test
    fun rejectsInvalidFrameTimingInsteadOfInventingTimestamps() {
        val metadata = DicomCineMetadata(
            transferSyntaxUid = "1.2.840.10008.1.2.1",
            numberOfFrames = 2,
            rows = 10,
            columns = 10,
            samplesPerPixel = 1,
            photometricInterpretation = "MONOCHROME2",
            bitsAllocated = 8,
            bitsStored = 8,
            pixelRepresentation = 0,
            frameTimeMs = null,
            frameTimeVectorMs = listOf(0.0),
            frameIncrementPointer = emptyList(),
            pixelSpacingRowMm = null,
            pixelSpacingColumnMm = null,
            primaryAngleDegrees = null,
            secondaryAngleDegrees = null,
            acquisitionDateTime = null
        )
        assertEquals(null, metadata.frameTimestampMillis(0))
        assertEquals(null, metadata.frameTimestampMillis(1))
    }

    @Test
    fun rejectsUnsupportedTransferSyntax() {
        val result = DicomXaMetadataReader.read(byteArrayOf(), 0, "1.2.840.10008.1.2.4.90")
        assertFalse(result.supported)
        assertFalse(result.stoppedAtPixelData)
    }

    @Test
    fun safelySkipsNestedUndefinedLengthSequencesBeforePixelData() {
        val nestedAttribute = element(0x0008, 0x0060, "CS", "XA")
        val nestedItem = itemTag(0xfffe, 0xe000, nestedAttribute.size.toLong()) + nestedAttribute
        val nestedSequence = elementHeader(0x0008, 0x2222, "SQ", 0xffffffffL) +
            nestedItem +
            itemTag(0xfffe, 0xe0dd, 0L)
        val outerItem = itemTag(0xfffe, 0xe000, 0xffffffffL) +
            nestedSequence +
            itemTag(0xfffe, 0xe00d, 0L)
        val bytes = dataset(
            elementHeader(0x0008, 0x1111, "SQ", 0xffffffffL),
            outerItem,
            itemTag(0xfffe, 0xe0dd, 0L),
            element(0x7fe0, 0x0010, "OW", byteArrayOf(1, 2))
        )
        val result = DicomXaMetadataReader.read(bytes, 0, "1.2.840.10008.1.2.1")
        assertTrue(result.supported)
        assertTrue(result.stoppedAtPixelData)
        assertEquals(2L, result.pixelDataLocation?.declaredLength)
    }

    @Test
    fun rejectsTruncatedUndefinedLengthSequence() {
        val bytes = elementHeader(0x0008, 0x1111, "SQ", 0xffffffffL) +
            itemTag(0xfffe, 0xe000, 0xffffffffL)
        val result = DicomXaMetadataReader.read(bytes, 0, "1.2.840.10008.1.2.1")
        assertFalse(result.supported)
        assertTrue(result.warnings.any { it.contains("Sequence") })
    }

    @Test
    fun readsWindowCenterWidthAndModalityRescaleAttributes() {
        val bytes = dataset(
            element(0x0028, 0x1050, "DS", "128\\\\256"),
            element(0x0028, 0x1051, "DS", "256\\\\512"),
            element(0x0028, 0x1052, "DS", "-1024"),
            element(0x0028, 0x1053, "DS", "2"),
            element(0x0028, 0x1056, "CS", "SIGMOID"),
            element(0x7fe0, 0x0010, "OW", byteArrayOf(1, 2))
        )
        val result = DicomXaMetadataReader.read(bytes, 0, "1.2.840.10008.1.2.1")
        assertTrue(result.supported)
        val metadata = result.metadata!!
        assertEquals(listOf(128.0, 256.0), metadata.windowCenters)
        assertEquals(listOf(256.0, 512.0), metadata.windowWidths)
        assertEquals(-1024.0, metadata.rescaleIntercept, 0.0001)
        assertEquals(2.0, metadata.rescaleSlope, 0.0001)
        assertEquals("SIGMOID", metadata.voiLutFunction)
    }

    @Test
    fun marksVoiLutSequenceAsUnsupportedForRendering() {
        val bytes = dataset(
            element(0x0028, 0x3010, "SQ", byteArrayOf()),
            element(0x7fe0, 0x0010, "OW", byteArrayOf(1, 2))
        )
        val result = DicomXaMetadataReader.read(bytes, 0, "1.2.840.10008.1.2.1")
        assertTrue(result.supported)
        assertTrue(result.metadata!!.voiLutSequencePresent)
    }

    private fun itemTag(group: Int, element: Int, length: Long): ByteArray =
        ByteArray(8).also {
            put16(it, 0, group)
            put16(it, 2, element)
            put32(it, 4, length)
        }

    private fun dataset(vararg elements: ByteArray): ByteArray =
        ByteArrayOutputStream().apply { elements.forEach { write(it) } }.toByteArray()

    private fun element(group: Int, element: Int, vr: String, value: String): ByteArray {
        var data = value.toByteArray(Charsets.US_ASCII)
        if (data.size % 2 != 0) data += if (vr == "UI") 0.toByte() else ' '.code.toByte()
        return element(group, element, vr, data)
    }

    private fun element(group: Int, element: Int, vr: String, value: ByteArray): ByteArray {
        val header = elementHeader(group, element, vr, value.size.toLong())
        return header + value
    }

    private fun elementHeader(group: Int, element: Int, vr: String, length: Long): ByteArray {
        val longVr = vr in setOf("OB", "OD", "OF", "OL", "OV", "OW", "SQ", "UC", "UR", "UT", "UN")
        val header = ByteArray(if (longVr) 12 else 8)
        put16(header, 0, group)
        put16(header, 2, element)
        header[4] = vr[0].code.toByte()
        header[5] = vr[1].code.toByte()
        if (longVr) {
            put32(header, 8, length)
        } else {
            put16(header, 6, length.toInt())
        }
        return header
    }

    private fun us(value: Int): ByteArray = byteArrayOf(
        (value and 0xff).toByte(), ((value ushr 8) and 0xff).toByte()
    )

    private fun put16(bytes: ByteArray, offset: Int, value: Int) {
        bytes[offset] = (value and 0xff).toByte()
        bytes[offset + 1] = ((value ushr 8) and 0xff).toByte()
    }

    private fun put32(bytes: ByteArray, offset: Int, value: Long) {
        put16(bytes, offset, value.toInt() and 0xffff)
        put16(bytes, offset + 2, (value ushr 16).toInt() and 0xffff)
    }
}
