package com.coronaryai.media

import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.util.Locale

/**
 * A user-selected local angiography asset. The original file is not copied or modified.
 * The URI is granted read access through Android's Storage Access Framework.
 */
data class LocalMediaAsset(
    val uri: Uri,
    val displayName: String,
    val mimeType: String,
    val sizeBytes: Long?,
    val hasPersistedReadPermission: Boolean
) {
    val isVideo: Boolean get() = mimeType.startsWith("video/")
    val isDicom: Boolean get() = mimeType == DICOM_MIME ||
        displayName.endsWith(".dcm", ignoreCase = true) ||
        displayName.endsWith(".dicom", ignoreCase = true)

    companion object {
        const val DICOM_MIME = "application/dicom"
    }
}

@Composable
fun MediaImportPanel(
    imagesOnly: Boolean = false,
    onMediaSelected: (LocalMediaAsset) -> Unit
) {
    val context = LocalContext.current
    var selectedAsset by remember { mutableStateOf<LocalMediaAsset?>(null) }
    var importError by remember { mutableStateOf<String?>(null) }

    val documentPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) {
            return@rememberLauncherForActivityResult
        }

        try {
            val resolver = context.contentResolver
            val mimeType = resolver.getType(uri).orEmpty().lowercase(Locale.ROOT)
            var displayName = uri.lastPathSegment ?: "angiography-file"
            var sizeBytes: Long? = null
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
                .use { cursor ->
                    if (cursor != null && cursor.moveToFirst()) {
                        val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                        if (nameIndex >= 0) {
                            displayName = cursor.getString(nameIndex) ?: displayName
                        }
                        sizeBytes = if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) {
                            cursor.getLong(sizeIndex)
                        } else {
                            null
                        }
                    }
                }

            val isDicomByName = displayName.endsWith(".dcm", ignoreCase = true) ||
                displayName.endsWith(".dicom", ignoreCase = true)
            val supported = if (imagesOnly) {
                mimeType.startsWith("image/")
            } else {
                mimeType.startsWith("image/") ||
                    mimeType.startsWith("video/") ||
                    mimeType == LocalMediaAsset.DICOM_MIME ||
                    (mimeType == "application/octet-stream" && isDicomByName)
            }

            if (!supported) {
                importError = if (imagesOnly) "فقط فایل تصویری ثابت مانند JPG، PNG یا WebP انتخاب کنید." else
                    "این فایل از نوع عکس، ویدئو یا DICOM شناسایی نشد."
                return@rememberLauncherForActivityResult
            }

            var persisted = true
            try {
                resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: SecurityException) {
                persisted = false
            } catch (_: IllegalArgumentException) {
                persisted = false
            }

            selectedAsset?.uri?.takeIf { it != uri }?.let { previousUri ->
                try {
                    resolver.releasePersistableUriPermission(
                        previousUri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                } catch (_: SecurityException) {
                    // The provider may already have revoked this grant.
                } catch (_: IllegalArgumentException) {
                    // No persistable grant was recorded for the previous URI.
                }
            }

            val asset = LocalMediaAsset(
                uri = uri,
                displayName = displayName,
                mimeType = mimeType.ifBlank {
                    if (isDicomByName) LocalMediaAsset.DICOM_MIME else "application/octet-stream"
                },
                sizeBytes = sizeBytes,
                hasPersistedReadPermission = persisted
            )
            selectedAsset = asset
            importError = if (persisted) null else
                "دسترسی فایل فقط برای نشست فعلی تضمین شده است؛ پیش از بستن برنامه باید پردازش شود."
            onMediaSelected(asset)
        } catch (error: Exception) {
            importError = "خواندن مشخصات فایل ناموفق بود: ${error.localizedMessage ?: "خطای ناشناخته"}"
        }
    }

    ElevatedCard {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                if (imagesOnly) "تحلیل تک‌تصویر آنژیوگرافی" else "ورود آنژیو از حافظه دستگاه",
                style = MaterialTheme.typography.titleLarge
            )
            Text(
                if (imagesOnly) "یک تصویر ثابت از عروق کرونر را از گوشی یا حافظه USB انتخاب کنید."
                else "عکس، ویدئو و فایل DICOM را از حافظه گوشی یا فضای ذخیره‌سازی متصل انتخاب کنید.",
                style = MaterialTheme.typography.bodyMedium
            )
            Button(
                onClick = {
                    importError = null
                    documentPicker.launch(
                        if (imagesOnly) arrayOf("image/*")
                        else arrayOf("image/*", "video/*", LocalMediaAsset.DICOM_MIME, "application/octet-stream")
                    )
                }
            ) {
                Text(if (imagesOnly) "انتخاب یک تصویر" else "انتخاب عکس، فیلم یا DICOM")
            }
            selectedAsset?.let { asset ->
                Text("فایل انتخاب‌شده: ${asset.displayName}")
                Text("نوع: ${asset.mimeType}")
                Text(
                    "حجم: ${asset.sizeBytes?.let { String.format(Locale.US, "%.1f MB", it / (1024.0 * 1024.0)) } ?: "نامشخص"}",
                    style = MaterialTheme.typography.bodySmall
                )
                Text(
                    when {
                        asset.isDicom -> "DICOM شناسایی شد؛ بررسی سربرگ و استخراج خودکار فریم‌های قابل پشتیبانی آغاز می‌شود. فایل فشرده یا ناسازگار با پیام فنی متوقف می‌شود."
                        asset.isVideo -> "ویدئو شناسایی شد؛ پس از آماده‌بودن موتور مدل محلی، نمونه‌برداری و تحلیل چندفریمی خودکار اجرا می‌شود."
                        else -> "تصویر شناسایی شد؛ بارگذاری خودکار، کنترل کیفیت و ارسال به موتور محلی پس از آماده‌بودن مدل انجام می‌شود."
                    },
                    style = MaterialTheme.typography.bodySmall
                )
            }
            importError?.let {
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
            Text(
                "فایل اصلی دست‌نخورده می‌ماند و به سرور ارسال نمی‌شود. انتخاب فایل به‌تنهایی به معنی تحلیل یا تأیید پزشکی آن نیست.",
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}
