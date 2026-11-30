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
    private companion object {
        // These Android providers expose on-device storage, removable storage or Downloads.
        // Third-party/cloud document providers are deliberately rejected for offline operation.
        val LOCAL_DOCUMENT_AUTHORITIES = setOf(
            "com.android.externalstorage.documents",
            "com.android.providers.media.documents",
            "com.android.providers.downloads.documents",
            "media"
        )
    }
    @Throws(IOException::class, IllegalArgumentException::class)
    fun extractSelectedFrames(
        uri: Uri,
        metadata: DicomCineMetadata,
        pixelData: DicomXaMetadataReader.PixelDataLocation,
        selectedFrameIndices: Set<Int>,
        onFrame: (DicomNativeFrameReader.Frame) -> Unit
    ): DicomNativeFrameReader.Result {
        when (uri.scheme) {
            ContentResolver.SCHEME_FILE -> Unit
            ContentResolver.SCHEME_CONTENT -> require(
                uri.authority in LOCAL_DOCUMENT_AUTHORITIES
            ) {
                "This provider is not on the local-only allowlist; cloud or unknown document providers are rejected."
            }
            else -> throw IllegalArgumentException(
                "Only approved local document providers or file:// URIs are accepted."
            )
        }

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
