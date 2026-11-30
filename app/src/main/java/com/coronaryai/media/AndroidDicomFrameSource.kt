package com.coronaryai.media

import android.content.ContentResolver
import android.net.Uri
import java.io.IOException

/**
 * Bridges Android's Storage Access Framework URI (USB/CD/document provider)
 * to the bounded sequential native DICOM frame reader.
 *
 * Call from a worker thread, never the main/UI thread. The caller must obtain
 * metadata and Pixel Data location from the same DICOM object and pass them
 * unchanged. This adapter does not persist, upload, or share patient data.
 */
class AndroidDicomFrameSource(
    private val contentResolver: ContentResolver
) {
    @Throws(IOException::class, IllegalArgumentException::class)
    fun extractSelectedFrames(
        uri: Uri,
        metadata: DicomCineMetadata,
        pixelData: DicomXaMetadataReader.PixelDataLocation,
        selectedFrameIndices: Set<Int>,
        onFrame: (DicomNativeFrameReader.Frame) -> Unit
    ): DicomNativeFrameReader.Result {
        require(uri.scheme == ContentResolver.SCHEME_CONTENT ||
            uri.scheme == ContentResolver.SCHEME_FILE
        ) { "Only local content:// or file:// document URIs are accepted." }

        val input = contentResolver.openInputStream(uri)
            ?: throw IOException("The selected local DICOM document cannot be opened.")

        return input.use {
            DicomNativeFrameReader.readSelectedFrames(
                input = it,
                transferSyntaxUid = metadata.transferSyntaxUid,
                metadata = metadata,
                pixelData = pixelData,
                selectedFrameIndices = selectedFrameIndices,
                onFrame = onFrame
            )
        }
    }
}
