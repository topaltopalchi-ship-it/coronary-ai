package com.coronaryai.media

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

@Composable
fun DicomMetadataReviewPanel(uri: android.net.Uri) {
    val context = LocalContext.current
    val mainExecutor = remember(context) { ContextCompat.getMainExecutor(context) }
    val worker = remember { Executors.newSingleThreadExecutor() }
    val active = remember { AtomicBoolean(true) }
    var loading by remember(uri) { mutableStateOf(false) }
    var result by remember(uri) { mutableStateOf<String?>(null) }

    DisposableEffect(worker) {
        active.set(true)
        onDispose {
            active.set(false)
            worker.shutdownNow()
        }
    }

    ElevatedCard {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("بررسی سربرگ DICOM", style = MaterialTheme.typography.titleLarge)
            Text(
                "فقط متادیتای ابتدایی فایل تا سقف ۱ مگابایت بررسی می‌شود. Pixel Data، فریم‌های Cine و اطلاعات تشخیصی خوانده نمی‌شوند.",
                style = MaterialTheme.typography.bodySmall
            )
            Button(
                enabled = !loading,
                onClick = {
                    loading = true
                    result = "در حال بررسی سربرگ محلی..."
                    worker.execute {
                        val inspected = try {
                            val output = ByteArrayOutputStream()
                            context.contentResolver.openInputStream(uri)?.use { input ->
                                val buffer = ByteArray(8192)
                                while (output.size() <= DicomPart10Inspector.MAX_HEADER_BYTES) {
                                    val remaining = DicomPart10Inspector.MAX_HEADER_BYTES + 1 - output.size()
                                    val count = input.read(buffer, 0, minOf(buffer.size, remaining))
                                    if (count < 0) break
                                    output.write(buffer, 0, count)
                                }
                            } ?: throw IllegalStateException("فایل از ارائه‌دهنده حافظه قابل خواندن نیست.")
                            DicomPart10Inspector.inspect(output.toByteArray()).let {
                                "Part 10: ${it.isPart10}\nTransfer Syntax: ${it.transferSyntaxUid ?: "نامشخص"}\n${it.message}"
                            }
                        } catch (error: Exception) {
                            "بررسی انجام نشد: ${error.localizedMessage ?: "خطای خواندن فایل"}"
                        }
                        mainExecutor.execute {
                            if (active.get()) {
                                result = inspected
                                loading = false
                            }
                        }
                    }
                }
            ) { Text("بررسی سربرگ فایل") }
            result?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium)
            }
            Text(
                "این بررسی فقط شناسایی قالب و Transfer Syntax است؛ فایل هنوز برای تحلیل تصویر یا گزارش پزشکی قابل استفاده نیست.",
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}
