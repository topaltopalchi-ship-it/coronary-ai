package com.coronaryai.media

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.PushbackInputStream

/**
 * Bounded, sequential DICOM Part 10 metadata reader.
 *
 * It reads from byte zero, retains only selected metadata values, skips unknown
 * defined-length values without buffering them, and stops at the Pixel Data header.
 * Explicit VR Little Endian is the only supported dataset syntax.
 */
object DicomXaStreamMetadataReader {
    private const val EXPLICIT_VR_LE = "1.2.840.10008.1.2.1"
    private const val MAX_SCAN_BYTES = 8L * 1024L * 1024L
    private const val MAX_SELECTED_VALUE_BYTES = 1024L * 1024L
    private val longVr = setOf("OB", "OD", "OF", "OL", "OV", "OW", "SQ", "UC", "UR", "UT", "UN")

    data class Result(
        val metadata: DicomCineMetadata?,
        val supported: Boolean,
        val stoppedAtPixelData: Boolean,
        val warnings: List<String>,
        val pixelDataLocation: DicomXaMetadataReader.PixelDataLocation? = null
    )

    private data class Header(val group: Int, val element: Int, val vr: String, val length: Long, val size: Int)

    @Throws(IOException::class)
    fun read(input: InputStream): Result {
        val stream = CountingPushbackInputStream(input)
        try {
            val prefix = stream.readExact(132)
            require(prefix.copyOfRange(128, 132).contentEquals(byteArrayOf(68, 73, 67, 77))) {
                "نشانگر DICM وجود ندارد؛ فایل Part 10 تأیید نشد."
            }

            var transferSyntax: String? = null
            while (true) {
                val tag = stream.readExactOrNull(4) ?: throw IOException("File Meta Information ناقص است.")
                val group = u16(tag, 0)
                val element = u16(tag, 2)
                if (group != 0x0002) {
                    stream.unread(tag)
                    break
                }
                val header = readHeaderAfterTag(stream, group, element)
                require(header.length != 0xffffffffL && header.length <= MAX_SELECTED_VALUE_BYTES) {
                    "عنصر File Meta Information دارای طول نامعتبر یا بیش از حد است."
                }
                if (element == 0x0010) {
                    require(header.vr == "UI" && header.length in 1L..64L) {
                        "Transfer Syntax UID نامعتبر است."
                    }
                    transferSyntax = String(stream.readExact(header.length.toInt()), Charsets.US_ASCII)
                        .trim('\u0000', ' ', '\r', '\n')
                } else {
                    stream.skipFully(header.length)
                }
                ensureBound(stream)
            }
            require(transferSyntax == EXPLICIT_VR_LE) {
                "فعلاً فقط Explicit VR Little Endian برای خواندن متادیتا پشتیبانی می‌شود."
            }

            var numberOfFrames = 1
            var rows = 0
            var columns = 0
            var samplesPerPixel: Int? = null
            var photometric: String? = null
            var bitsAllocated: Int? = null
            var bitsStored: Int? = null
            var pixelRepresentation: Int? = null
            var frameTime: Double? = null
            var frameTimeVector = emptyList<Double>()
            var frameIncrementPointer = emptyList<Int>()
            var spacingRow: Double? = null
            var spacingColumn: Double? = null
            var primaryAngle: Double? = null
            var secondaryAngle: Double? = null
            var acquisitionDateTime: String? = null
            var windowCenters = emptyList<Double>()
            var windowWidths = emptyList<Double>()
            var rescaleIntercept = 0.0
            var rescaleSlope = 1.0
            var voiLutFunction = "LINEAR"
            var voiLutSequencePresent = false
            var modalityLutSequencePresent = false

            while (true) {
                ensureBound(stream)
                val tag = stream.readExactOrNull(4) ?: throw IOException("Pixel Data پیش از پایان فایل پیدا نشد.")
                val group = u16(tag, 0)
                val element = u16(tag, 2)
                val header = readHeaderAfterTag(stream, group, element)

                if (group == 0x7fe0 && element == 0x0010) {
                    require(header.vr == "OB" || header.vr == "OW") {
                        "VR عنصر Pixel Data پشتیبانی نمی‌شود."
                    }
                    val location = DicomXaMetadataReader.PixelDataLocation(
                        valueOffset = stream.position.toInt(),
                        declaredLength = header.length.takeUnless { it == 0xffffffffL },
                        valueRepresentation = header.vr,
                        undefinedLength = header.length == 0xffffffffL
                    )
                    val metadata = DicomCineMetadata(
                        transferSyntax, numberOfFrames, rows, columns, samplesPerPixel,
                        photometric, bitsAllocated, bitsStored, pixelRepresentation, frameTime,
                        frameTimeVector, frameIncrementPointer, spacingRow, spacingColumn,
                        primaryAngle, secondaryAngle, acquisitionDateTime,
                        windowCenters = windowCenters, windowWidths = windowWidths,
                        rescaleIntercept = rescaleIntercept, rescaleSlope = rescaleSlope,
                        voiLutFunction = voiLutFunction, voiLutSequencePresent = voiLutSequencePresent,
                        modalityLutSequencePresent = modalityLutSequencePresent
                    )
                    return Result(metadata, true, true, metadata.validate().warnings, location)
                }

                if (group == 0x0028 && element in setOf(0x3000, 0x3010)) {
                    require(header.vr == "SQ") { "LUT Sequence has an unexpected VR." }
                    if (element == 0x3000) modalityLutSequencePresent = true else voiLutSequencePresent = true
                    if (header.length == 0xffffffffL) skipUndefinedSequence(stream) else stream.skipFully(header.length)
                    continue
                }
                if (header.length == 0xffffffffL) {
                    require(header.vr == "SQ") {
                        "عنصر با طول نامعین غیر از Sequence پیش از Pixel Data دیده شد."
                    }
                    skipUndefinedSequence(stream)
                    continue
                }

                val selected = isSelected(group, element)
                if (selected) {
                    require(header.length <= MAX_SELECTED_VALUE_BYTES) {
                        "مقدار یکی از ویژگی‌های منتخب از سقف مجاز بزرگ‌تر است."
                    }
                    val value = stream.readExact(header.length.toInt())
                    val text = { String(value, Charsets.US_ASCII).trim('\u0000', ' ', '\\', '\r', '\n') }
                    when (group to element) {
                        0x0028 to 0x0002 -> { require(header.vr == "US" && value.size == 2); samplesPerPixel = u16(value, 0) }
                        0x0028 to 0x0004 -> { require(header.vr == "CS"); photometric = text() }
                        0x0028 to 0x0008 -> { require(header.vr == "IS"); numberOfFrames = text().toInt() }
                        0x0028 to 0x0010 -> { require(header.vr == "US" && value.size == 2); rows = u16(value, 0) }
                        0x0028 to 0x0011 -> { require(header.vr == "US" && value.size == 2); columns = u16(value, 0) }
                        0x0028 to 0x0030 -> {
                            require(header.vr == "DS")
                            val v = text().split('\\').map { it.toDouble() }
                            require(v.size == 2); spacingRow = v[0]; spacingColumn = v[1]
                        }
                        0x0028 to 0x0009 -> {
                            require(header.vr == "AT" && value.size % 4 == 0)
                            frameIncrementPointer = (value.indices step 4).map { (u16(value, it) shl 16) or u16(value, it + 2) }
                        }
                        0x0028 to 0x0100 -> { require(header.vr == "US" && value.size == 2); bitsAllocated = u16(value, 0) }
                        0x0028 to 0x0101 -> { require(header.vr == "US" && value.size == 2); bitsStored = u16(value, 0) }
                        0x0028 to 0x0103 -> { require(header.vr == "US" && value.size == 2); pixelRepresentation = u16(value, 0) }
                        0x0028 to 0x1050 -> { require(header.vr == "DS"); windowCenters = text().split('\\').map { it.toDouble() } }
                        0x0028 to 0x1051 -> { require(header.vr == "DS"); windowWidths = text().split('\\').map { it.toDouble() } }
                        0x0028 to 0x1052 -> { require(header.vr == "DS"); rescaleIntercept = text().toDouble() }
                        0x0028 to 0x1053 -> { require(header.vr == "DS"); rescaleSlope = text().toDouble() }
                        0x0028 to 0x1056 -> { require(header.vr == "CS"); voiLutFunction = text() }
                        0x0018 to 0x1063 -> { require(header.vr == "DS"); frameTime = text().toDouble() }
                        0x0018 to 0x1065 -> { require(header.vr == "DS"); frameTimeVector = text().split('\\').map { it.toDouble() } }
                        0x0018 to 0x1510 -> { require(header.vr == "DS"); primaryAngle = text().toDouble() }
                        0x0018 to 0x1511 -> { require(header.vr == "DS"); secondaryAngle = text().toDouble() }
                        0x0008 to 0x002a -> { require(header.vr == "DT"); acquisitionDateTime = text() }
                    }
                } else {
                    stream.skipFully(header.length)
                }
            }
        } catch (error: Exception) {
            return Result(null, false, false, listOf(error.message ?: "خواندن جریانی DICOM ناموفق بود."))
        }
    }

    private fun isSelected(group: Int, element: Int): Boolean =
        (group == 0x0028 && element in setOf(0x0002, 0x0004, 0x0008, 0x0009, 0x0010, 0x0011, 0x0030, 0x0100, 0x0101, 0x0103, 0x1050, 0x1051, 0x1052, 0x1053, 0x1056)) ||
        (group == 0x0018 && element in setOf(0x1063, 0x1065, 0x1510, 0x1511)) ||
        (group == 0x0008 && element == 0x002a)

    private fun readHeaderAfterTag(stream: CountingPushbackInputStream, group: Int, element: Int): Header {
        val vrBytes = stream.readExact(2)
        val vr = String(vrBytes, Charsets.US_ASCII)
        require(vr in setOf("AE","AS","AT","CS","DA","DS","DT","FL","FD","IS","LO","LT","OB","OD","OF","OL","OV","OW","PN","SH","SL","SQ","SS","ST","SV","TM","UC","UI","UL","UN","UR","US","UT","UV")) {
            "VR نامعتبر در Dataset."
        }
        return if (vr in longVr) {
            val reserved = stream.readExact(2)
            require(reserved[0] == 0.toByte() && reserved[1] == 0.toByte())
            Header(group, element, vr, u32(stream.readExact(4), 0), 12)
        } else {
            Header(group, element, vr, u16(stream.readExact(2), 0).toLong(), 8)
        }
    }

    private fun skipUndefinedSequence(stream: CountingPushbackInputStream) {
        while (true) {
            ensureBound(stream)
            val tag = stream.readExact(4)
            val group = u16(tag, 0)
            val element = u16(tag, 2)
            val length = u32(stream.readExact(4), 0)
            if (group == 0xfffe && element == 0xe0dd) {
                require(length == 0L) { "Sequence Delimitation Item نامعتبر است." }
                return
            }
            require(group == 0xfffe && element == 0xe000) { "ساختار Sequence نامعتبر است." }
            if (length == 0xffffffffL) skipUndefinedItem(stream) else stream.skipFully(length)
        }
    }

    private fun skipUndefinedItem(stream: CountingPushbackInputStream) {
        while (true) {
            ensureBound(stream)
            val tag = stream.readExact(4)
            val group = u16(tag, 0)
            val element = u16(tag, 2)
            if (group == 0xfffe && element == 0xe00d) {
                require(u32(stream.readExact(4), 0) == 0L) { "Item Delimitation Item نامعتبر است." }
                return
            }
            require(group != 0xfffe) { "Delimiter نامنتظره در Sequence." }
            val header = readHeaderAfterTag(stream, group, element)
            if (header.length == 0xffffffffL) {
                require(header.vr == "SQ") { "عنصر undefined-length غیر از SQ پشتیبانی نمی‌شود." }
                skipUndefinedSequence(stream)
            } else stream.skipFully(header.length)
        }
    }

    private fun ensureBound(stream: CountingPushbackInputStream) {
        require(stream.position <= MAX_SCAN_BYTES) { "متادیتای DICOM از سقف ۸ مگابایت عبور کرد." }
    }

    private fun u16(data: ByteArray, offset: Int): Int =
        (data[offset].toInt() and 0xff) or ((data[offset + 1].toInt() and 0xff) shl 8)

    private fun u32(data: ByteArray, offset: Int): Long =
        u16(data, offset).toLong() or (u16(data, offset + 2).toLong() shl 16)

    private class CountingPushbackInputStream(input: InputStream) : PushbackInputStream(input, 4) {
        var position: Long = 0
            private set

        override fun read(): Int {
            val value = super.read()
            if (value >= 0) position++
            return value
        }

        override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
            val count = super.read(bytes, offset, length)
            if (count > 0) position += count
            return count
        }

        override fun unread(bytes: ByteArray) {
            super.unread(bytes)
            position -= bytes.size
        }

        fun readExact(count: Int): ByteArray {
            val result = ByteArray(count)
            var offset = 0
            while (offset < count) {
                val read = read(result, offset, count - offset)
                if (read < 0) throw IOException("فایل DICOM پیش از تکمیل سربرگ به پایان رسید.")
                if (read == 0) continue
                offset += read
            }
            return result
        }

        fun readExactOrNull(count: Int): ByteArray? {
            val first = read()
            if (first < 0) return null
            val rest = readExact(count - 1)
            return byteArrayOf(first.toByte()) + rest
        }

        fun skipFully(count: Long) {
            require(count >= 0 && count <= 0xffffffffL) { "طول عنصر DICOM نامعتبر است." }
            var remaining = count
            val buffer = ByteArray(8192)
            while (remaining > 0) {
                val skipped = skip(remaining)
                if (skipped > 0) {
                    remaining -= skipped
                    position += skipped
                } else {
                    val read = read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                    if (read < 0) throw IOException("عنصر DICOM ناقص است.")
                    if (read == 0) continue
                    remaining -= read
                }
                if (position > MAX_SCAN_BYTES) throw IOException("متادیتای DICOM از سقف ۸ مگابایت عبور کرد.")
            }
        }
    }
}
