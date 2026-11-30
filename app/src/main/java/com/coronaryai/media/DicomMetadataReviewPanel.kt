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

private fun resultPixelDataSummary(
    location: DicomXaMetadataReader.PixelDataLocation?
): String? {
    location ?: return null
    val length = if (location.undefinedLength) "نامعین" else location.declaredLength?.toString() ?: "نامشخص"
    return "VR=${location.valueRepresentation}، offset=${location.valueOffset}، length=$length بایت؛ بدون رمزگشایی"
}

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
                "متادیتای ابتدایی فایل تا سقف ۱ مگابایت بررسی می‌شود. در حال حاضر فقط بخشی از متادیتای Explicit VR Little Endian خوانده می‌شود؛ Pixel Data و فریم‌های تصویری رمزگشایی نمی‌شوند.",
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
                                while (output.size() < DicomPart10Inspector.MAX_HEADER_BYTES) {
                                    val remaining = DicomPart10Inspector.MAX_HEADER_BYTES - output.size()
                                    val count = input.read(buffer, 0, minOf(buffer.size, remaining))
                                    if (count < 0) break
                                    output.write(buffer, 0, count)
                                }
                            } ?: throw IllegalStateException("فایل از ارائه‌دهنده حافظه قابل خواندن نیست.")
                            val bytes = output.toByteArray()
                            val inspected = DicomPart10Inspector.inspect(bytes)
                            val metadataResult = if (
                                inspected.isPart10 &&
                                inspected.transferSyntaxUid == "1.2.840.10008.1.2.1" &&
                                inspected.datasetOffset != null
                            ) {
                                DicomXaMetadataReader.read(
                                    bytes,
                                    inspected.datasetOffset,
                                    inspected.transferSyntaxUid
                                )
                            } else null
                            buildString {
                                append("Part 10: ${inspected.isPart10}")
                                append("\nTransfer Syntax: ${inspected.transferSyntaxUid ?: "نامشخص"}")
                                append("\n${inspected.message}")
                                append("\nخواندن متادیتا: ${if (inspected.metadataReaderSupported) "پشتیبانی محدود" else "در این نسخه پشتیبانی نمی‌شود"}")
                                append("\nرمزگشایی فریم‌های تصویری: ${if (inspected.pixelDecoderSupported) "فعال" else "هنوز پیاده‌سازی نشده"}")
                                if (metadataResult?.supported == true) {
                                    val metadata = metadataResult.metadata
                                    if (metadata != null) {
                                        append("\n\nاطلاعات Cine:")
                                        append("\nتعداد فریم: ${metadata.numberOfFrames}")
                                        append("\nابعاد: ${metadata.columns} × ${metadata.rows}")
                                        append("\nSamples per Pixel: ${metadata.samplesPerPixel ?: "نامشخص"}")
                                        append("\nPhotometric: ${metadata.photometricInterpretation ?: "نامشخص"}")
                                        append("\nFrame Time: ${metadata.frameTimeMs ?: "نامشخص"} ms")
                                        append("\nFrame Time Vector: ${metadata.frameTimeVectorMs.size} مقدار")
                                        append("\nزاویه‌های دستگاه: ${metadata.primaryAngleDegrees ?: "نامشخص"} / ${metadata.secondaryAngleDegrees ?: "نامشخص"}")
                                        append("\nPixel Spacing: ${metadata.pixelSpacingRowMm ?: "نامشخص"} / ${metadata.pixelSpacingColumnMm ?: "نامشخص"}")
                                        append("\nاعتبار ساختاری متادیتا: ${metadata.validate().structurallyValid}")
                                        resultPixelDataSummary(metadataResult.pixelDataLocation)?.let { summary ->
                                            append("\nPixel Data: ").append(summary)
                                        }
                                    }
                                } else if (metadataResult != null) {
                                    append("\n\nخواندن متادیتای Dataset کامل نشد:")
                                    metadataResult.warnings.forEach { warning -> append("\n• ").append(warning) }
                                }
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
                "این نسخه فقط متادیتای ساختاری را می‌خواند؛ Pixel Data رمزگشایی نمی‌شود و هیچ تحلیل تصویری، اندازه‌گیری یا گزارش پزشکی انجام نمی‌شود. Pixel Spacing به‌تنهایی کالیبراسیون معتبر QCA نیست.",
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}
