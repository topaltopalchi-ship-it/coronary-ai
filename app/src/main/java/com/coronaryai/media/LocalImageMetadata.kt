package com.coronaryai.media

import android.content.ContentResolver
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import java.security.MessageDigest
import java.util.Locale
import java.io.InputStream

/**
 * Local-only provenance for an imported still image.
 * The source URI is deliberately not retained or logged in this metadata object.
 */
data class LocalImageMetadata(
    val displayName: String,
    val mimeType: String,
    val sizeBytes: Long?,
    val originalWidth: Int?,
    val originalHeight: Int?,
    val sha256: String,
    val importedAtEpochMillis: Long
)

object LocalImageMetadataReader {
    /**
     * Reads metadata and computes SHA-256 with a bounded buffer.
     * The image bytes are streamed and are never loaded into a byte array.
     */
    fun read(contentResolver: ContentResolver, uri: Uri): LocalImageMetadata {
        var displayName = "angiography-image"
        var sizeBytes: Long? = null
        contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
            null,
            null,
            null
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (nameIndex >= 0) displayName = cursor.getString(nameIndex) ?: displayName
                if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) sizeBytes = cursor.getLong(sizeIndex)
            }
        }

        val mimeType = contentResolver.getType(uri)
            ?.lowercase(Locale.ROOT)
            .orEmpty()
            .ifBlank { "application/octet-stream" }

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        val boundsStream = contentResolver.openInputStream(uri)
            ?: error("امکان بازکردن فایل تصویر وجود ندارد.")
        boundsStream.use { input ->
            BitmapFactory.decodeStream(input, null, bounds)
        }

        val hashStream = contentResolver.openInputStream(uri)
            ?: error("خواندن جریان تصویر برای محاسبه شناسه امن ناموفق بود.")
        val sha256 = hashStream.use { sha256Hex(it) }

        return LocalImageMetadata(
            displayName = displayName,
            mimeType = mimeType,
            sizeBytes = sizeBytes,
            originalWidth = bounds.outWidth.takeIf { it > 0 },
            originalHeight = bounds.outHeight.takeIf { it > 0 },
            sha256 = sha256,
            importedAtEpochMillis = System.currentTimeMillis()
        )
    }

}

internal fun sha256Hex(input: InputStream): String {
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(64 * 1024)
    while (true) {
        val count = input.read(buffer)
        if (count < 0) break
        if (count > 0) digest.update(buffer, 0, count)
    }
    return digest.digest().joinToString("") { byte ->
        "%02x".format(Locale.ROOT, byte.toInt() and 0xff)
    }
}

/** Creates a stable local source identifier without retaining the content URI. */
internal fun stableLocalImageSourceId(sha256: String?, fallbackName: String): String {
    val normalizedHash = sha256?.lowercase(Locale.ROOT)
    return if (normalizedHash != null && normalizedHash.matches(Regex("[0-9a-f]{64}"))) {
        "local-image-sha256-$normalizedHash"
    } else {
        "local-image-${fallbackName.ifBlank { "selected" }}"
    }
}
