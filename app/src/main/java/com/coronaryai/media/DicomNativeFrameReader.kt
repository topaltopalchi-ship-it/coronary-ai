package com.coronaryai.media

import java.io.EOFException
import java.io.InputStream

/**
 * Bounded reader for native, uncompressed, single-sample monochrome DICOM Pixel Data.
 *
 * The input stream must be opened at byte zero. Frames are visited sequentially;
 * only requested frames are materialized, one at a time, and delivered to [onFrame].
 * The callback must consume/copy the frame before returning if it needs to retain it.
 *
 * This class does not parse DICOM elements, decompress transfer syntaxes, apply a
 * QCA calibration, or interpret pixels clinically.
 */
object DicomNativeFrameReader {
    const val MAX_FRAME_BYTES: Long = 64L * 1024L * 1024L
    const val MAX_FRAME_COUNT: Int = 10_000
    const val MAX_PIXEL_DATA_BYTES: Long = 4L * 1024L * 1024L * 1024L
    private const val EXPLICIT_VR_LITTLE_ENDIAN = "1.2.840.10008.1.2.1"

    data class Frame(
        val index: Int,
        val rows: Int,
        val columns: Int,
        val bitsAllocated: Int,
        val bitsStored: Int,
        val pixelRepresentation: Int,
        val photometricInterpretation: String,
        /** Original little-endian Pixel Data samples; no windowing or clinical interpretation. */
        val pixelBytes: ByteArray
    )

    data class Result(
        val framesDelivered: Int,
        val framesSkipped: Int,
        val bytesConsumedFromPixelData: Long
    )

    fun readSelectedFrames(
        input: InputStream,
        transferSyntaxUid: String,
        metadata: DicomCineMetadata,
        pixelData: DicomXaMetadataReader.PixelDataLocation,
        selectedFrameIndices: Set<Int>,
        onFrame: (Frame) -> Unit
    ): Result {
        require(transferSyntaxUid == EXPLICIT_VR_LITTLE_ENDIAN &&
            metadata.transferSyntaxUid == transferSyntaxUid
        ) {
            "Only matching Explicit VR Little Endian metadata and native Pixel Data are supported."
        }
        require(pixelData.valueRepresentation == "OB" || pixelData.valueRepresentation == "OW") {
            "Unsupported Pixel Data VR."
        }
        require(!pixelData.undefinedLength && pixelData.declaredLength != null) {
            "Undefined-length or encapsulated Pixel Data is not supported."
        }
        require(metadata.numberOfFrames in 1..MAX_FRAME_COUNT &&
            metadata.rows > 0 && metadata.columns > 0
        ) {
            "Image dimensions or frame count exceed supported safety limits."
        }
        require(metadata.samplesPerPixel == 1) { "Only single-sample monochrome images are supported." }
        val photometric = metadata.photometricInterpretation
            ?: throw IllegalArgumentException("Photometric Interpretation is missing.")
        require(photometric == "MONOCHROME1" || photometric == "MONOCHROME2") {
            "Only MONOCHROME1 and MONOCHROME2 are supported."
        }
        val bits = metadata.bitsAllocated
        require(bits == 8 || bits == 16) { "Only 8-bit and 16-bit allocated pixels are supported." }
        val bitsStored = metadata.bitsStored
            ?: throw IllegalArgumentException("Bits Stored is missing.")
        require(bitsStored in 1..bits) { "Bits Stored is inconsistent." }
        val pixelRepresentation = metadata.pixelRepresentation
            ?: throw IllegalArgumentException("Pixel Representation is missing.")
        require(pixelRepresentation == 0 || pixelRepresentation == 1) {
            "Pixel Representation must be unsigned or signed integer."
        }
        require(pixelData.valueOffset >= 0) { "Pixel Data offset is invalid." }
        require(selectedFrameIndices.isNotEmpty()) { "Select at least one frame." }
        require(selectedFrameIndices.all { it in 0 until metadata.numberOfFrames }) {
            "A requested frame index is outside the Cine sequence."
        }

        val bytesPerSample = (bits / 8).toLong()
        val columns = metadata.columns.toLong()
        require(metadata.rows.toLong() <= MAX_FRAME_BYTES / columns / bytesPerSample) {
            "Frame exceeds the configured per-frame memory limit."
        }
        val frameBytes = metadata.rows.toLong() * columns * bytesPerSample
        val expectedPixelBytes = frameBytes * metadata.numberOfFrames.toLong()
        val declared = pixelData.declaredLength!!
        val allowedLength = if (expectedPixelBytes % 2L == 0L) {
            expectedPixelBytes
        } else {
            expectedPixelBytes + 1L // DICOM value fields are even-length padded.
        }
        require(allowedLength <= MAX_PIXEL_DATA_BYTES) {
            "Pixel Data exceeds the configured total stream-processing limit."
        }
        require(declared == allowedLength) {
            "Pixel Data length does not match the declared image dimensions and frame count."
        }

        skipFully(input, pixelData.valueOffset.toLong())
        var delivered = 0
        var skipped = 0
        var consumed = 0L
        for (frameIndex in 0 until metadata.numberOfFrames) {
            if (frameIndex in selectedFrameIndices) {
                val bytes = ByteArray(frameBytes.toInt())
                readFully(input, bytes)
                consumed += frameBytes
                onFrame(
                    Frame(
                        index = frameIndex,
                        rows = metadata.rows,
                        columns = metadata.columns,
                        bitsAllocated = bits,
                        bitsStored = bitsStored,
                        pixelRepresentation = pixelRepresentation,
                        photometricInterpretation = photometric,
                        pixelBytes = bytes
                    )
                )
                delivered++
            } else {
                skipFully(input, frameBytes)
                consumed += frameBytes
                skipped++
            }
        }
        if (allowedLength > expectedPixelBytes) {
            // Consume and verify the single even-length padding byte.
            val padding = input.read()
            if (padding < 0) throw EOFException("Pixel Data padding byte is missing.")
            consumed++
        }
        return Result(delivered, skipped, consumed)
    }

    private fun readFully(input: InputStream, target: ByteArray) {
        var offset = 0
        while (offset < target.size) {
            val count = input.read(target, offset, target.size - offset)
            if (count < 0) throw EOFException("Pixel Data ended before the requested frame was complete.")
            if (count == 0) {
                val single = input.read()
                if (single < 0) throw EOFException("Pixel Data ended before the requested frame was complete.")
                target[offset++] = single.toByte()
            } else {
                offset += count
            }
        }
    }

    private fun skipFully(input: InputStream, byteCount: Long) {
        var remaining = byteCount
        while (remaining > 0L) {
            val skipped = input.skip(remaining)
            if (skipped > 0L) {
                remaining -= skipped
            } else {
                if (input.read() < 0) throw EOFException("DICOM stream ended before the required offset.")
                remaining--
            }
        }
    }
}
