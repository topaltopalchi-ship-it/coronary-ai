package com.coronaryai.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DicomPart10InspectorTest {
    @Test fun detectsExplicitVrLittleEndianWithoutClaimingPixelDecode() {
        val result = DicomPart10Inspector.inspect(fileWithTransferSyntax("1.2.840.10008.1.2.1"))
        assertTrue(result.isPart10)
        assertEquals("1.2.840.10008.1.2.1", result.transferSyntaxUid)
        assertEquals(DicomPart10Inspector.TransferSyntaxSupport.NATIVE_UNCOMPRESSED, result.support)
        assertTrue(result.message.contains("رمزگشایی"))
    }

    @Test fun identifiesCompressedTransferSyntaxAsNotDecoded() {
        val result = DicomPart10Inspector.inspect(fileWithTransferSyntax("1.2.840.10008.1.2.4.90"))
        assertEquals(DicomPart10Inspector.TransferSyntaxSupport.COMPRESSED_OR_ENCAPSULATED, result.support)
    }


    @Test fun distinguishesRecognizedNativeSyntaxFromMetadataParserSupport() {
        val implicit = DicomPart10Inspector.inspect(fileWithTransferSyntax("1.2.840.10008.1.2"))
        val bigEndian = DicomPart10Inspector.inspect(fileWithTransferSyntax("1.2.840.10008.1.2.2"))
        val explicit = DicomPart10Inspector.inspect(fileWithTransferSyntax("1.2.840.10008.1.2.1"))

        assertEquals(DicomPart10Inspector.TransferSyntaxSupport.NATIVE_UNCOMPRESSED, implicit.support)
        assertEquals(DicomPart10Inspector.TransferSyntaxSupport.NATIVE_UNCOMPRESSED, bigEndian.support)
        assertFalse(implicit.metadataReaderSupported)
        assertFalse(bigEndian.metadataReaderSupported)
        assertTrue(explicit.metadataReaderSupported)
        assertFalse(implicit.pixelDecoderSupported)
        assertFalse(bigEndian.pixelDecoderSupported)
        assertFalse(explicit.pixelDecoderSupported)
    }

    @Test fun rejectsMissingDicmMarker() {
        val bytes = ByteArray(140)
        val result = DicomPart10Inspector.inspect(bytes)
        assertFalse(result.isPart10)
    }

    @Test fun rejectsTruncatedMetaElement() {
        val bytes = fileWithTransferSyntax("1.2.840.10008.1.2.1").copyOf(140)
        val result = DicomPart10Inspector.inspect(bytes)
        assertFalse(result.isPart10)
    }

    @Test fun rejectsOversizedHeaderBuffer() {
        val result = DicomPart10Inspector.inspect(ByteArray(DicomPart10Inspector.MAX_HEADER_BYTES + 1))
        assertFalse(result.isPart10)
    }

    private fun fileWithTransferSyntax(uid: String): ByteArray {
        val value = (uid + "\u0000").toByteArray(Charsets.US_ASCII)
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
