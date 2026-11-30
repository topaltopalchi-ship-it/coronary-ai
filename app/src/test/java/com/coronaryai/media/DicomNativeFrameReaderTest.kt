package com.coronaryai.media

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayInputStream

class DicomNativeFrameReaderTest {
    private fun metadata(
        rows: Int = 2,
        columns: Int = 2,
        frames: Int = 3,
        bits: Int = 8,
        photometric: String = "MONOCHROME2"
    ) = DicomCineMetadata(
        transferSyntaxUid = "1.2.840.10008.1.2.1",
        numberOfFrames = frames,
        rows = rows,
        columns = columns,
        samplesPerPixel = 1,
        photometricInterpretation = photometric,
        bitsAllocated = bits,
        bitsStored = bits,
        pixelRepresentation = 0,
        frameTimeMs = null,
        frameTimeVectorMs = emptyList(),
        frameIncrementPointer = emptyList(),
        pixelSpacingRowMm = null,
        pixelSpacingColumnMm = null,
        primaryAngleDegrees = null,
        secondaryAngleDegrees = null,
        acquisitionDateTime = null
    )

    private fun location(offset: Int, length: Long, vr: String = "OB") =
        DicomXaMetadataReader.PixelDataLocation(offset, length, vr, false)

    @Test
    fun emitsOnlySelectedEightBitFramesInOriginalOrder() {
        val bytes = byteArrayOf(9, 9, 9, 9, 9) +
            byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12)
        val emitted = mutableListOf<DicomNativeFrameReader.Frame>()

        val result = DicomNativeFrameReader.readSelectedFrames(
            ByteArrayInputStream(bytes),
            "1.2.840.10008.1.2.1",
            metadata(),
            location(5, 12),
            setOf(0, 2)
        ) { emitted += it }

        assertEquals(2, result.framesDelivered)
        assertEquals(1, result.framesSkipped)
        assertEquals(listOf(0, 2), emitted.map { it.index })
        assertArrayEquals(byteArrayOf(1, 2, 3, 4), emitted[0].pixelBytes)
        assertArrayEquals(byteArrayOf(9, 10, 11, 12), emitted[1].pixelBytes)
    }

    @Test
    fun preservesSixteenBitLittleEndianSamplesWithoutWindowing() {
        val bytes = byteArrayOf(0, 0, 0, 0, 0, 0, 0, 0) +
            byteArrayOf(0x34, 0x12, 0x78, 0x56, 0x11, 0x22, 0x33, 0x44)
        var emitted: DicomNativeFrameReader.Frame? = null

        DicomNativeFrameReader.readSelectedFrames(
            ByteArrayInputStream(bytes),
            "1.2.840.10008.1.2.1",
            metadata(rows = 1, columns = 2, frames = 2, bits = 16),
            location(8, 8, "OW"),
            setOf(0)
        ) { emitted = it }

        assertArrayEquals(byteArrayOf(0x34, 0x12, 0x78, 0x56), emitted!!.pixelBytes)
        assertEquals(16, emitted!!.bitsAllocated)
    }

    @Test
    fun supportsOddLengthPixelPayloadWithSingleDICOMPaddingByte() {
        val bytes = byteArrayOf(7, 7, 7, 7) + byteArrayOf(1, 2, 3, 0)
        var emitted: DicomNativeFrameReader.Frame? = null

        val result = DicomNativeFrameReader.readSelectedFrames(
            ByteArrayInputStream(bytes),
            "1.2.840.10008.1.2.1",
            metadata(rows = 1, columns = 3, frames = 1),
            location(4, 4),
            setOf(0)
        ) { emitted = it }

        assertArrayEquals(byteArrayOf(1, 2, 3), emitted!!.pixelBytes)
        assertEquals(4L, result.bytesConsumedFromPixelData)
    }

    @Test
    fun rejectsCompressedSyntaxAndUndefinedLengthPixelData() {
        assertThrows(IllegalArgumentException::class.java) {
            DicomNativeFrameReader.readSelectedFrames(
                ByteArrayInputStream(ByteArray(32)),
                "1.2.840.10008.1.2.4.90",
                metadata(),
                location(0, 12),
                setOf(0)
            ) { }
        }
        assertThrows(IllegalArgumentException::class.java) {
            DicomNativeFrameReader.readSelectedFrames(
                ByteArrayInputStream(ByteArray(32)),
                "1.2.840.10008.1.2.1",
                metadata(),
                DicomXaMetadataReader.PixelDataLocation(0, null, "OB", true),
                setOf(0)
            ) { }
        }
    }

    @Test
    fun rejectsLengthMismatchAndOutOfRangeFrameSelection() {
        assertThrows(IllegalArgumentException::class.java) {
            DicomNativeFrameReader.readSelectedFrames(
                ByteArrayInputStream(ByteArray(32)),
                "1.2.840.10008.1.2.1",
                metadata(),
                location(0, 11),
                setOf(0)
            ) { }
        }
        assertThrows(IllegalArgumentException::class.java) {
            DicomNativeFrameReader.readSelectedFrames(
                ByteArrayInputStream(ByteArray(32)),
                "1.2.840.10008.1.2.1",
                metadata(),
                location(0, 12),
                setOf(3)
            ) { }
        }
    }

    @Test
    fun rejectsOversizedFrameBeforeAllocation() {
        assertThrows(IllegalArgumentException::class.java) {
            DicomNativeFrameReader.readSelectedFrames(
                ByteArrayInputStream(ByteArray(0)),
                "1.2.840.10008.1.2.1",
                metadata(rows = Int.MAX_VALUE, columns = Int.MAX_VALUE, frames = 1, bits = 16),
                location(0, 0),
                setOf(0)
            ) { }
        }
    }
    @Test
    fun rejectsMetadataTransferSyntaxMismatch() {
        assertThrows(IllegalArgumentException::class.java) {
            DicomNativeFrameReader.readSelectedFrames(
                ByteArrayInputStream(ByteArray(32)),
                "1.2.840.10008.1.2.1",
                metadata().copy(transferSyntaxUid = "1.2.840.10008.1.2"),
                location(0, 12),
                setOf(0)
            ) { }
        }
    }

    @Test
    fun rejectsExcessiveFrameCountBeforeReadingStream() {
        assertThrows(IllegalArgumentException::class.java) {
            DicomNativeFrameReader.readSelectedFrames(
                ByteArrayInputStream(ByteArray(0)),
                "1.2.840.10008.1.2.1",
                metadata(frames = DicomNativeFrameReader.MAX_FRAME_COUNT + 1),
                location(0, 1),
                setOf(0)
            ) { }
        }
    }

}
