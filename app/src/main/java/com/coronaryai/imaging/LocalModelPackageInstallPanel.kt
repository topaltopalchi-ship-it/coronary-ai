package com.coronaryai.imaging

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Local-only SAF ZIP import. The verified model is not loaded or executed. */
@Composable
fun LocalModelPackageInstallPanel() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var status by remember {
        mutableStateOf("بسته مدل پژوهشی را از حافظه گوشی یا USB انتخاب کنید.")
    }

    val picker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                busy = true
                status = "در حال بررسی بسته محلی..."
                status = withContext(Dispatchers.IO) {
                    try {
                        require(uri.scheme == "content" &&
                            uri.authority in LOCAL_DOCUMENT_AUTHORITIES
                        ) {
                            "فقط حافظه محلی و USB پشتیبانی می‌شوند؛ منابع ابری رد شدند."
                        }
                        val input = context.contentResolver.openInputStream(uri)
                            ?: error("فایل انتخاب‌شده قابل خواندن نیست.")
                        when (val installResult = LocalModelPackageInstaller.install(
                            archive = input,
                            privateModelRoot = File(context.filesDir, "local-models")
                        )) {
                            is LocalModelPackageInstallResult.Installed ->
                                "بسته ${installResult.model.descriptor.modelId} نسخه " +
                                    "${installResult.model.descriptor.version} نصب و SHA-256 آن تأیید شد. " +
                                    "مدل هنوز بارگذاری یا اجرا نشده است."
                            is LocalModelPackageInstallResult.Rejected ->
                                "بسته رد شد: ${installResult.reason}"
                        }
                    } catch (failure: Exception) {
                        "نصب انجام نشد: " + (failure.message ?: "خطای نامشخص")
                    }
                }
                busy = false
            }
        }
    }

    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("نصب بسته مدل آفلاین", style = MaterialTheme.typography.titleMedium)
            Text(
                "قالب ZIP شامل manifest.json و فایل TFLite است. فقط منابع محلی مجازند؛ " +
                    "نصب موفق به‌معنی اعتبارسنجی بالینی یا فعال شدن تشخیص نیست.",
                style = MaterialTheme.typography.bodySmall
            )
            Button(
                onClick = { picker.launch(arrayOf("application/zip", "application/octet-stream")) },
                enabled = !busy
            ) {
                Text(if (busy) "در حال بررسی..." else "انتخاب بسته از حافظه یا USB")
            }
            Text(status, style = MaterialTheme.typography.bodySmall)
        }
    }
}

private val LOCAL_DOCUMENT_AUTHORITIES = setOf(
    "com.android.externalstorage.documents",
    "com.android.providers.media.documents",
    "com.android.providers.downloads.documents",
    "media"
)
