package com.coronaryai.media

/**
 * Bounded DICOM Part 10 file-meta inspector.
 *
 * Reads only the 128-byte preamble, DICM marker and group 0002 metadata.
 * It deliberately does not decode Pixel Data or claim support for a transfer syntax.
 */
object DicomPart10Inspector {
    const val MAX_HEADER_BYTES = 1024 * 1024
    private const val PREAMBLE_SIZE = 128
    private const val PREFIX_SIZE = PREAMBLE_SIZE + 4
    private val VALID_VR = setOf(
        "AE", "AS", "AT", "CS", "DA", "DS", "DT", "FL", "FD", "IS", "LO", "LT",
        "OB", "OD", "OF", "OL", "OV", "OW", "PN", "SH", "SL", "SQ", "SS", "ST",
        "SV", "TM", "UC", "UI", "UL", "UN", "UR", "US", "UT", "UV"
    )
    private val LONG_LENGTH_VR = setOf("OB", "OD", "OF", "OL", "OV", "OW", "SQ", "UC", "UR", "UT", "UN")

    enum class TransferSyntaxSupport { NATIVE_UNCOMPRESSED, COMPRESSED_OR_ENCAPSULATED, DEFLATED, UNKNOWN }

    data class Result(
        val isPart10: Boolean,
        val transferSyntaxUid: String?,
        val support: TransferSyntaxSupport,
        val message: String,
        val datasetOffset: Int? = null,
        /** True only when the current metadata reader can parse this transfer syntax. */
        val metadataReaderSupported: Boolean = false,
        /** No Pixel Data decoder is connected in this build. */
        val pixelDecoderSupported: Boolean = false
    )

    fun inspect(bytes: ByteArray): Result {
        if (bytes.size < PREFIX_SIZE || bytes.size > MAX_HEADER_BYTES) {
            return unsupported("اندازه سربرگ DICOM خارج از محدوده مجاز است.")
        }
        if (bytes[PREAMBLE_SIZE] != 'D'.code.toByte() || bytes[PREAMBLE_SIZE + 1] != 'I'.code.toByte() ||
            bytes[PREAMBLE_SIZE + 2] != 'C'.code.toByte() || bytes[PREAMBLE_SIZE + 3] != 'M'.code.toByte()
        ) return unsupported("نشانگر DICM وجود ندارد؛ فایل Part 10 تأیید نشد.")

        var offset = PREFIX_SIZE
        var transferSyntax: String? = null
        try {
            while (offset < bytes.size) {
                // Read the group first. The bounded buffer may end inside the dataset;
                // that is not a malformed File Meta Information header.
                if (bytes.size - offset < 2) break
                val group = u16(bytes, offset)
                if (group != 0x0002) break

                if (bytes.size - offset < 8) {
                    return unsupported("سربرگ یکی از عناصر متادیتای DICOM ناقص است.")
                }
                val element = u16(bytes, offset + 2)
                val vr = ascii(bytes, offset + 4, 2)
                if (vr !in VALID_VR) return unsupported("VR در سربرگ DICOM نامعتبر است.")

                val headerSize: Int
                val valueLength: Long
                if (vr in LONG_LENGTH_VR) {
                    if (bytes.size - offset < 12) return unsupported("سربرگ متادیتای DICOM ناقص است.")
                    // Explicit VR long-length fields reserve two zero bytes.
                    if (bytes[offset + 6] != 0.toByte() || bytes[offset + 7] != 0.toByte()) {
                        return unsupported("ساختار طول عنصر DICOM نامعتبر است.")
                    }
                    headerSize = 12
                    valueLength = u32(bytes, offset + 8)
                } else {
                    headerSize = 8
                    valueLength = u16(bytes, offset + 6).toLong()
                }

                val valueStart = offset + headerSize
                if (valueLength > MAX_HEADER_BYTES || valueStart.toLong() + valueLength > bytes.size) {
                    return unsupported("متادیتای DICOM ناقص یا بزرگ‌تر از محدوده خوانده‌شده است.")
                }
                if (element == 0x0010) {
                    if (transferSyntax != null || vr != "UI" || valueLength == 0L || valueLength > 64L) {
                        return unsupported("فیلد Transfer Syntax UID در متادیتای DICOM نامعتبر است.")
                    }
                    transferSyntax = ascii(bytes, valueStart, valueLength.toInt())
                        .trim('\u0000', ' ', '\n', '\r')
                    if (!isValidUid(transferSyntax)) {
                        return unsupported("Transfer Syntax UID معتبر نیست.")
                    }
                }
                offset = valueStart + valueLength.toInt()
            }
        } catch (_: IndexOutOfBoundsException) {
            return unsupported("سربرگ DICOM ناقص است.")
        }

        if (transferSyntax.isNullOrBlank()) {
            return unsupported("فایل Part 10 تأیید نشد؛ Transfer Syntax UID معتبر پیدا نشد.")
        }
        val support = when {
            transferSyntax == "1.2.840.10008.1.2" ||
                transferSyntax == "1.2.840.10008.1.2.1" ||
                transferSyntax == "1.2.840.10008.1.2.2" -> TransferSyntaxSupport.NATIVE_UNCOMPRESSED
            transferSyntax == "1.2.840.10008.1.2.1.99" -> TransferSyntaxSupport.DEFLATED
            transferSyntax.startsWith("1.2.840.10008.1.2.4") ||
                transferSyntax == "1.2.840.10008.1.2.5" -> TransferSyntaxSupport.COMPRESSED_OR_ENCAPSULATED
            else -> TransferSyntaxSupport.UNKNOWN
        }
        return Result(
            true,
            transferSyntax,
            support,
            when (support) {
                TransferSyntaxSupport.NATIVE_UNCOMPRESSED -> "Transfer Syntax بدون فشرده‌سازی شناسایی شد؛ رمزگشایی Pixel Data هنوز فعال نیست."
                TransferSyntaxSupport.COMPRESSED_OR_ENCAPSULATED -> "Transfer Syntax فشرده شناسایی شد؛ decoder سازگار هنوز متصل نیست."
                TransferSyntaxSupport.DEFLATED -> "Transfer Syntax از نوع Deflated شناسایی شد؛ پردازش آن هنوز فعال نیست."
                TransferSyntaxSupport.UNKNOWN -> "Transfer Syntax ناشناخته است؛ پردازش پیکسل متوقف شد."
            },
            offset,
            metadataReaderSupported = transferSyntax == "1.2.840.10008.1.2.1",
            pixelDecoderSupported = false
        )
    }

    private fun isValidUid(value: String): Boolean =
        value.isNotEmpty() &&
            value.length <= 64 &&
            value.all { it in '0'..'9' || it == '.' } &&
            !value.startsWith('.') &&
            !value.endsWith('.') &&
            !value.contains("..")

    private fun unsupported(message: String) =
        Result(false, null, TransferSyntaxSupport.UNKNOWN, message)

    private fun u16(data: ByteArray, offset: Int): Int =
        (data[offset].toInt() and 0xff) or ((data[offset + 1].toInt() and 0xff) shl 8)

    private fun u32(data: ByteArray, offset: Int): Long =
        (u16(data, offset).toLong()) or ((u16(data, offset + 2).toLong()) shl 16)

    private fun ascii(data: ByteArray, offset: Int, length: Int): String =
        String(data, offset, length, Charsets.US_ASCII)
}
