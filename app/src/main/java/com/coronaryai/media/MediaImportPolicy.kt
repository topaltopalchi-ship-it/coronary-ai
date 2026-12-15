package com.coronaryai.media

import java.util.Locale

/**
 * Conservative MIME/extension gate for the document picker.
 * Extensions are used only when the provider reports a generic or missing MIME type.
 */
internal object MediaImportPolicy {
    private val stillImageExtensions = setOf(
        "jpg", "jpeg", "png", "webp", "bmp", "gif", "tif", "tiff", "heic", "heif"
    )

    fun isSupported(mimeType: String?, displayName: String, imagesOnly: Boolean): Boolean {
        val mime = mimeType.orEmpty().trim().lowercase(Locale.ROOT)
        val extension = displayName.substringAfterLast('.', "").lowercase(Locale.ROOT)

        if (imagesOnly) {
            if (mime.startsWith("image/")) return true
            return (mime.isBlank() || mime == "application/octet-stream") &&
                extension in stillImageExtensions
        }

        val isDicomByName = extension == "dcm" || extension == "dicom"
        return mime.startsWith("image/") ||
            mime.startsWith("video/") ||
            mime == LocalMediaAsset.DICOM_MIME ||
            (mime == "application/octet-stream" && isDicomByName)
    }
}
