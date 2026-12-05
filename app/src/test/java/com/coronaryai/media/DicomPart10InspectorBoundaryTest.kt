package com.coronaryai.media

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DicomPart10InspectorBoundaryTest {
    @Test fun acceptsBoundedReadEndingAtDatasetBoundary() {
        val bytes = validFileWithTransferSyntax() + byteArrayOf(0x08)
        val result = DicomPart10Inspector.inspect(bytes)
        assertTrue(result.isPart10)
        assertTrue(result.transferSyntaxUid == "1.2.840.10008.1.2.1")
    }

    @Test fun rejectsTruncatedFileMetaElementHeader() {
        val bytes = validFileWithTransferSyntax() + byteArrayOf(0x02, 0x00, 0x20)
        assertFalse(DicomPart10Inspector.inspect(bytes).isPart10)
    }

    @Test fun rejectsUnknownExplicitVr() {
        val bytes = validFileWithTransferSyntax()
        bytes[136] = 'Z'.code.toByte()
        bytes[137] = 'Z'.code.toByte()
        assertFalse(DicomPart10Inspector.inspect(bytes).isPart10)
    }

    @Test fun rejectsMalformedTransferSyntaxUid() {
        val bytes = validFileWithTransferSyntax()
        // Transfer Syntax UID value starts at byte 140.
        bytes[140] = '.'.code.toByte()
        assertFalse(DicomPart10Inspector.inspect(bytes).isPart10)
    }

    private fun validFileWithTransferSyntax(): ByteArray {
        val value = "1.2.840.10008.1.2.1\u0000".toByteArray(Charsets.US_ASCII)
        val element = ByteArray(8 + value.size)
        element[0] = 0x02
        element[1] = 0x00
        element[2] = 0x10
        element[3] = 0x00
        element[4] = 'U'.code.toByte()
        element[5] = 'I'.code.toByte()
        element[6] = (value.size and 0xff).toByte()
        element[7] = ((value.size ushr 8) and 0xff).toByte()
        value.copyInto(element, 8)
        return ByteArray(132).also {
            it[128] = 'D'.code.toByte()
            it[129] = 'I'.code.toByte()
            it[130] = 'C'.code.toByte()
            it[131] = 'M'.code.toByte()
        } + element
    }
}
