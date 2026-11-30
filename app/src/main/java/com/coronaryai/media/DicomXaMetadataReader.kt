package com.coronaryai.media

/**
 * Reads selected top-level XA/Cine attributes from Explicit VR Little Endian datasets.
 *
 * This is a metadata reader only: it stops at Pixel Data and never decodes image samples.
 * Undefined-length sequences and other transfer syntaxes are rejected conservatively.
 */
object DicomXaMetadataReader {
    private const val EXPLICIT_VR_LITTLE_ENDIAN = "1.2.840.10008.1.2.1"
    private const val MAX_METADATA_SCAN_BYTES = DicomPart10Inspector.MAX_HEADER_BYTES
    private val longLengthVr = setOf("OB", "OD", "OF", "OL", "OV", "OW", "SQ", "UC", "UR", "UT", "UN")

    data class PixelDataLocation(
        val valueOffset: Int,
        val declaredLength: Long?,
        val valueRepresentation: String,
        val undefinedLength: Boolean
    )

    data class Result(
        val metadata: DicomCineMetadata?,
        val supported: Boolean,
        val stoppedAtPixelData: Boolean,
        val warnings: List<String>,
        val pixelDataLocation: PixelDataLocation? = null
    )

    fun read(
        bytes: ByteArray,
        datasetOffset: Int,
        transferSyntaxUid: String
    ): Result {
        if (transferSyntaxUid != EXPLICIT_VR_LITTLE_ENDIAN) {
            return failure("فعلاً فقط Explicit VR Little Endian برای خواندن متادیتا پشتیبانی می‌شود.")
        }
        if (datasetOffset < 0 || datasetOffset > bytes.size) {
            return failure("شروع Dataset خارج از محدوده فایل است.")
        }

        val scanEnd = minOf(bytes.size, datasetOffset + MAX_METADATA_SCAN_BYTES)
        var offset = datasetOffset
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
        var pixelSpacingRow: Double? = null
        var pixelSpacingColumn: Double? = null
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
        val warnings = mutableListOf<String>()

        while (offset < scanEnd) {
            if (scanEnd - offset < 8) {
                warnings += "Dataset پیش از رسیدن به Pixel Data ناقص یا بریده شده است."
                return Result(null, false, false, warnings)
            }
            val group = u16(bytes, offset)
            val element = u16(bytes, offset + 2)
            if (group == 0x7fe0 && element == 0x0010) {
                val vr = ascii(bytes, offset + 4, 2)
                if (vr != "OB" && vr != "OW") {
                    return failure("VR عنصر Pixel Data برای Explicit VR Little Endian پشتیبانی نمی‌شود.", warnings)
                }
                if (scanEnd - offset < 12 || bytes[offset + 6] != 0.toByte() || bytes[offset + 7] != 0.toByte()) {
                    return failure("سربرگ Pixel Data ناقص یا نامعتبر است.", warnings)
                }
                val declaredLength = u32(bytes, offset + 8)
                val location = PixelDataLocation(
                    valueOffset = offset + 12,
                    declaredLength = declaredLength.takeUnless { it == 0xffffffffL },
                    valueRepresentation = vr,
                    undefinedLength = declaredLength == 0xffffffffL
                )
                val metadata = buildMetadata(
                    transferSyntaxUid, numberOfFrames, rows, columns, samplesPerPixel,
                    photometric, bitsAllocated, bitsStored, pixelRepresentation, frameTime,
                    frameTimeVector, frameIncrementPointer, pixelSpacingRow, pixelSpacingColumn,
                    primaryAngle, secondaryAngle, acquisitionDateTime, warnings,
                    windowCenters, windowWidths, rescaleIntercept, rescaleSlope,
                    voiLutFunction, voiLutSequencePresent, modalityLutSequencePresent
                )
                return Result(
                    metadata, true, true, metadata.validate().warnings, location
                )
            }

            val vr = ascii(bytes, offset + 4, 2)
            if (!isValidVr(vr)) return failure("VR نامعتبر در Dataset.", warnings)
            val headerSize: Int
            val length: Long
            if (vr in longLengthVr) {
                if (scanEnd - offset < 12) return failure("سربرگ عنصر Dataset ناقص است.", warnings)
                if (bytes[offset + 6] != 0.toByte() || bytes[offset + 7] != 0.toByte()) {
                    return failure("ساختار طول عنصر Dataset نامعتبر است.", warnings)
                }
                headerSize = 12
                length = u32(bytes, offset + 8)
            } else {
                headerSize = 8
                length = u16(bytes, offset + 6).toLong()
            }

            if (group == 0x0028 && element in setOf(0x3000, 0x3010)) {
                if (vr != "SQ") return failure("LUT Sequence has an unexpected VR.", warnings)
                if (element == 0x3000) modalityLutSequencePresent = true else voiLutSequencePresent = true
                if (length == 0xffffffffL) {
                    val sequenceEnd = skipUndefinedLengthSequence(bytes, offset + headerSize, scanEnd)
                        ?: return failure("VOI LUT Sequence is incomplete or invalid.", warnings)
                    offset = sequenceEnd
                } else {
                    val valueStart = offset + headerSize
                    if (valueStart.toLong() + length > scanEnd) return failure("VOI LUT Sequence exceeds metadata bounds.", warnings)
                    offset = valueStart + length.toInt()
                }
                continue
            }
            if (length == 0xffffffffL) {
                if (vr != "SQ") {
                    return failure(
                        "عنصر با طول نامعین غیر از Sequence پیش از Pixel Data دیده شد؛ Dataset متوقف شد.",
                        warnings
                    )
                }
                val sequenceEnd = skipUndefinedLengthSequence(bytes, offset + headerSize, scanEnd)
                    ?: return failure(
                        "ساختار Sequence با طول نامعین ناقص یا نامعتبر است؛ Dataset متوقف شد.",
                        warnings
                    )
                offset = sequenceEnd
                continue
            }
            val valueStart = offset + headerSize
            if (length > MAX_METADATA_SCAN_BYTES || valueStart.toLong() + length > scanEnd) {
                return failure("مقدار عنصر Dataset ناقص یا بزرگ‌تر از سقف خواندن متادیتاست.", warnings)
            }
            val valueLength = length.toInt()

            try {
                when (group to element) {
                    0x0028 to 0x0002 -> { requireVr(vr, "US"); samplesPerPixel = readUs(bytes, valueStart, valueLength) }
                    0x0028 to 0x0004 -> { requireVr(vr, "CS"); photometric = readText(bytes, valueStart, valueLength) }
                    0x0028 to 0x0008 -> { requireVr(vr, "IS"); numberOfFrames = readText(bytes, valueStart, valueLength).toInt() }
                    0x0028 to 0x0010 -> { requireVr(vr, "US"); rows = readUs(bytes, valueStart, valueLength) }
                    0x0028 to 0x0011 -> { requireVr(vr, "US"); columns = readUs(bytes, valueStart, valueLength) }
                    0x0028 to 0x0030 -> {
                        requireVr(vr, "DS")
                        val values = readDecimalValues(bytes, valueStart, valueLength)
                        if (values.size == 2) {
                            pixelSpacingRow = values[0]
                            pixelSpacingColumn = values[1]
                        } else return failure("Pixel Spacing باید دقیقاً دو مقدار معتبر داشته باشد.", warnings)
                    }
                    0x0028 to 0x0009 -> {
                        requireVr(vr, "AT")
                        if (valueLength % 4 != 0) return failure("Frame Increment Pointer طول نامعتبر دارد.", warnings)
                        else frameIncrementPointer = (0 until valueLength step 4).map { readU32Int(bytes, valueStart + it) }
                    }
                    0x0028 to 0x0100 -> { requireVr(vr, "US"); bitsAllocated = readUs(bytes, valueStart, valueLength) }
                    0x0028 to 0x0101 -> { requireVr(vr, "US"); bitsStored = readUs(bytes, valueStart, valueLength) }
                    0x0028 to 0x0103 -> { requireVr(vr, "US"); pixelRepresentation = readUs(bytes, valueStart, valueLength) }
                    0x0028 to 0x1050 -> { requireVr(vr, "DS"); windowCenters = readDecimalValues(bytes, valueStart, valueLength) }
                    0x0028 to 0x1051 -> { requireVr(vr, "DS"); windowWidths = readDecimalValues(bytes, valueStart, valueLength) }
                    0x0028 to 0x1052 -> { requireVr(vr, "DS"); rescaleIntercept = readDecimalValues(bytes, valueStart, valueLength).singleOrNull() ?: throw IllegalArgumentException("Invalid Rescale Intercept.") }
                    0x0028 to 0x1053 -> { requireVr(vr, "DS"); rescaleSlope = readDecimalValues(bytes, valueStart, valueLength).singleOrNull() ?: throw IllegalArgumentException("Invalid Rescale Slope.") }
                    0x0028 to 0x1056 -> { requireVr(vr, "CS"); voiLutFunction = readText(bytes, valueStart, valueLength) }
                    0x0018 to 0x1063 -> { requireVr(vr, "DS"); frameTime = readDecimalValues(bytes, valueStart, valueLength).singleOrNull() ?: throw IllegalArgumentException("Invalid Frame Time.") }
                    0x0018 to 0x1065 -> { requireVr(vr, "DS"); frameTimeVector = readDecimalValues(bytes, valueStart, valueLength) }
                    0x0018 to 0x1510 -> { requireVr(vr, "DS"); primaryAngle = readDecimalValues(bytes, valueStart, valueLength).singleOrNull() ?: throw IllegalArgumentException("Invalid Primary Angle.") }
                    0x0018 to 0x1511 -> { requireVr(vr, "DS"); secondaryAngle = readDecimalValues(bytes, valueStart, valueLength).singleOrNull() ?: throw IllegalArgumentException("Invalid Secondary Angle.") }
                    0x0008 to 0x002a -> { requireVr(vr, "DT"); acquisitionDateTime = readText(bytes, valueStart, valueLength) }
                }
            } catch (_: RuntimeException) {
                return failure("مقدار یکی از ویژگی‌های منتخب DICOM نامعتبر است؛ خواندن Dataset به‌صورت محافظه‌کارانه متوقف شد.", warnings)
            }
            offset = valueStart + valueLength
        }
        return failure("Pixel Data در محدوده متادیتای خوانده‌شده پیدا نشد.", warnings)
    }


    /**
     * Skips an undefined-length Explicit VR Little Endian sequence without interpreting
     * nested clinical attributes. Every item and delimiter is bounds-checked.
     */
    private fun skipUndefinedLengthSequence(data: ByteArray, start: Int, limit: Int): Int? {
        var cursor = start
        while (cursor <= limit - 8) {
            val group = u16(data, cursor)
            val element = u16(data, cursor + 2)
            val length = u32(data, cursor + 4)
            if (group == 0xfffe && element == 0xe0dd) {
                if (length != 0L) return null
                return cursor + 8
            }
            if (group != 0xfffe || element != 0xe000) return null
            val itemStart = cursor + 8
            cursor = if (length == 0xffffffffL) {
                skipUndefinedLengthItem(data, itemStart, limit) ?: return null
            } else {
                if (length > Int.MAX_VALUE || itemStart.toLong() + length > limit) return null
                itemStart + length.toInt()
            }
        }
        return null
    }

    /** Skips one undefined-length sequence item until its Item Delimitation Item. */
    private fun skipUndefinedLengthItem(data: ByteArray, start: Int, limit: Int): Int? {
        var cursor = start
        while (cursor <= limit - 8) {
            val group = u16(data, cursor)
            val element = u16(data, cursor + 2)
            if (group == 0xfffe && element == 0xe00d) {
                return if (u32(data, cursor + 4) == 0L) cursor + 8 else null
            }
            if (group == 0xfffe) return null
            if (cursor > limit - 8) return null
            val vr = ascii(data, cursor + 4, 2)
            if (!isValidVr(vr)) return null
            val headerSize: Int
            val length: Long
            if (vr in longLengthVr) {
                if (cursor > limit - 12 || data[cursor + 6] != 0.toByte() ||
                    data[cursor + 7] != 0.toByte()
                ) return null
                headerSize = 12
                length = u32(data, cursor + 8)
            } else {
                headerSize = 8
                length = u16(data, cursor + 6).toLong()
            }
            val valueStart = cursor + headerSize
            if (length == 0xffffffffL) {
                if (vr != "SQ") return null
                cursor = skipUndefinedLengthSequence(data, valueStart, limit) ?: return null
            } else {
                if (length > Int.MAX_VALUE || valueStart.toLong() + length > limit) return null
                cursor = valueStart + length.toInt()
            }
        }
        return null
    }

    private fun buildMetadata(
        transferSyntaxUid: String, numberOfFrames: Int, rows: Int, columns: Int,
        samplesPerPixel: Int?, photometric: String?, bitsAllocated: Int?, bitsStored: Int?,
        pixelRepresentation: Int?, frameTime: Double?, frameTimeVector: List<Double>,
        frameIncrementPointer: List<Int>, pixelSpacingRow: Double?, pixelSpacingColumn: Double?,
        primaryAngle: Double?, secondaryAngle: Double?, acquisitionDateTime: String?,
        warnings: List<String>, windowCenters: List<Double>, windowWidths: List<Double>,
        rescaleIntercept: Double, rescaleSlope: Double, voiLutFunction: String,
        voiLutSequencePresent: Boolean, modalityLutSequencePresent: Boolean
    ) = DicomCineMetadata(
        transferSyntaxUid, numberOfFrames, rows, columns, samplesPerPixel, photometric,
        bitsAllocated, bitsStored, pixelRepresentation, frameTime, frameTimeVector,
        frameIncrementPointer, pixelSpacingRow, pixelSpacingColumn, primaryAngle,
        secondaryAngle, acquisitionDateTime, warnings, windowCenters, windowWidths,
        rescaleIntercept, rescaleSlope, voiLutFunction, voiLutSequencePresent, modalityLutSequencePresent
    )

    private fun failure(message: String, warnings: List<String> = emptyList()) =
        Result(null, false, false, warnings + message)

    private fun isValidVr(vr: String) = vr in setOf(
        "AE", "AS", "AT", "CS", "DA", "DS", "DT", "FL", "FD", "IS", "LO", "LT",
        "OB", "OD", "OF", "OL", "OV", "OW", "PN", "SH", "SL", "SQ", "SS", "ST",
        "SV", "TM", "UC", "UI", "UL", "UN", "UR", "US", "UT", "UV"
    )

    private fun requireVr(actual: String, expected: String) {
        require(actual == expected) { "Unexpected VR for selected DICOM attribute." }
    }

    private fun readUs(data: ByteArray, offset: Int, length: Int): Int {
        require(length == 2)
        return u16(data, offset)
    }

    private fun readText(data: ByteArray, offset: Int, length: Int): String =
        String(data, offset, length, Charsets.US_ASCII).trim('\u0000', ' ', '\\', '\r', '\u000A')

    private fun readDecimalValues(data: ByteArray, offset: Int, length: Int): List<Double> =
        readText(data, offset, length).split('\\').map { token ->
            token.trim().toDoubleOrNull() ?: throw IllegalArgumentException("Invalid DICOM decimal value.")
        }

    private fun readU32Int(data: ByteArray, offset: Int): Int {
        val group = u16(data, offset)
        val element = u16(data, offset + 2)
        return (group shl 16) or element
    }

    private fun u16(data: ByteArray, offset: Int): Int =
        (data[offset].toInt() and 0xff) or ((data[offset + 1].toInt() and 0xff) shl 8)

    private fun u32(data: ByteArray, offset: Int): Long =
        u16(data, offset).toLong() or (u16(data, offset + 2).toLong() shl 16)

    private fun ascii(data: ByteArray, offset: Int, length: Int): String =
        String(data, offset, length, Charsets.US_ASCII)
}
