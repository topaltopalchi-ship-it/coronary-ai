package com.coronaryai.media

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Local-only preview bridge: bounded metadata parse -> native Pixel Data reader -> display bitmaps.
 * This is a technical decode preview, not coronary segmentation, QCA, or clinical interpretation.
 */
@Composable
fun DicomNativeFramePreviewPanel(uri: Uri) {
    val context = LocalContext.current
    val mainExecutor = remember(context) { ContextCompat.getMainExecutor(context) }
    val worker = remember { Executors.newSingleThreadExecutor() }
    val active = remember { AtomicBoolean(true) }
    var loading by remember(uri) { mutableStateOf(false) }
    var status by remember(uri) { mutableStateOf<String?>(null) }
    var previews by remember(uri) { mutableStateOf<List<Bitmap>>(emptyList()) }

    DisposableEffect(worker) {
        active.set(true)
        onDispose {
            active.set(false)
            worker.shutdownNow()
        }
    }
    DisposableEffect(previews) {
        onDispose { previews.forEach { if (!it.isRecycled) it.recycle() } }
    }

    ElevatedCard {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("استخراج فریم‌های DICOM", style = MaterialTheme.typography.titleLarge)
            Text(
                "این بخش فقط برای فایل Part 10 با Explicit VR Little Endian، تصویر تک‌کاناله MONOCHROME و Pixel Data خامِ بدون فشرده‌سازی فعال است. در صورت وجود ساختار یا فشرده‌سازی پشتیبانی‌نشده، پردازش متوقف می‌شود.",
                style = MaterialTheme.typography.bodySmall
            )
            Button(
                enabled = !loading,
                onClick = {
                    loading = true
                    status = "در حال خواندن متادیتا و استخراج فریم‌ها..."
                    worker.execute {
                        val generated = mutableListOf<Bitmap>()
                        val outcome = try {
                            val headerOutput = ByteArrayOutputStream()
                            context.contentResolver.openInputStream(uri)?.use { input ->
                                val buffer = ByteArray(8192)
                                while (headerOutput.size() < DicomPart10Inspector.MAX_HEADER_BYTES) {
                                    val remaining = DicomPart10Inspector.MAX_HEADER_BYTES - headerOutput.size()
                                    val count = input.read(buffer, 0, minOf(buffer.size, remaining))
                                    if (count < 0) break
                                    if (count == 0) {
                                        val single = input.read()
                                        if (single < 0) break
                                        headerOutput.write(single)
                                    } else {
                                        headerOutput.write(buffer, 0, count)
                                    }
                                }
                            } ?: throw IllegalStateException("فایل محلی قابل خواندن نیست.")

                            val header = headerOutput.toByteArray()
                            val inspected = DicomPart10Inspector.inspect(header)
                            require(inspected.isPart10 && inspected.datasetOffset != null) {
                                "فایل DICOM Part 10 معتبر یا کامل در محدوده سربرگ خوانده‌شده نیست."
                            }
                            require(inspected.transferSyntaxUid == "1.2.840.10008.1.2.1") {
                                "این نسخه فقط Explicit VR Little Endian را پشتیبانی می‌کند."
                            }
                            val parsed = DicomXaMetadataReader.read(
                                header,
                                inspected.datasetOffset,
                                inspected.transferSyntaxUid
                            )
                            require(parsed.supported && parsed.metadata != null && parsed.pixelDataLocation != null) {
                                parsed.warnings.joinToString(" ").ifBlank { "متادیتا یا محل Pixel Data قابل خواندن نیست." }
                            }
                            val metadata = parsed.metadata!!
                            val validation = metadata.validate()
                            require(validation.structurallyValid) {
                                validation.warnings.joinToString(" ").ifBlank { "متادیتای DICOM معتبر نیست." }
                            }
                            val indices = listOf(0, metadata.numberOfFrames / 2, metadata.numberOfFrames - 1).distinct().toSet()
                            AndroidDicomFrameSource(context.contentResolver).extractSelectedFrames(
                                uri = uri,
                                metadata = metadata,
                                pixelData = parsed.pixelDataLocation!!,
                                selectedFrameIndices = indices
                            ) { frame ->
                                generated += frame.toDisplayBitmap()
                            }
                            "استخراج ${generated.size} فریم نمونه با موفقیت انجام شد. این فقط رمزگشایی فنی پیکسل‌هاست."
                        } catch (error: Exception) {
                            generated.forEach { if (!it.isRecycled) it.recycle() }
                            generated.clear()
                            "استخراج انجام نشد: ${error.localizedMessage ?: "ساختار یا فرمت فایل پشتیبانی نمی‌شود."}"
                        }
                        mainExecutor.execute {
                            if (active.get()) {
                                previews = generated.toList()
                                status = outcome
                                loading = false
                            } else {
                                generated.forEach { if (!it.isRecycled) it.recycle() }
                            }
                        }
                    }
                }
            ) { Text(if (loading) "در حال استخراج..." else "استخراج فریم‌های نمونه") }

            status?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
            previews.forEachIndexed { index, bitmap ->
                Text("فریم نمونه ${index + 1}", style = MaterialTheme.typography.labelLarge)
                Image(
                    bitmap = bitmap.asImageBitmap(),
                    contentDescription = "پیش‌نمایش فریم خام DICOM",
                    modifier = Modifier.fillMaxWidth().heightIn(max = 300.dp),
                    contentScale = ContentScale.Fit
                )
            }
            Text(
                "توجه: این پیش‌نمایش هیچ تشخیص عروق، اندازه‌گیری QCA، محاسبه SYNTAX یا پیشنهاد درمانی انجام نمی‌دهد.",
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

private fun DicomNativeFrameReader.Frame.toDisplayBitmap(): Bitmap {
    // Bound preview memory independently of the source DICOM resolution.
    val maxDimension = 1024
    val scale = maxOf(
        rows.toDouble() / maxDimension,
        columns.toDouble() / maxDimension,
        1.0
    )
    val outputRows = (rows / scale).toInt().coerceAtLeast(1)
    val outputColumns = (columns / scale).toInt().coerceAtLeast(1)
    val pixelCount = outputRows.toLong() * outputColumns.toLong()
    require(pixelCount in 1L..(maxDimension.toLong() * maxDimension)) {
        "Preview dimensions exceed the configured memory limit."
    }

    val output = IntArray(pixelCount.toInt())
    val mask = (1 shl bitsStored) - 1
    val signedOffset = 1 shl (bitsStored - 1)
    val minimum = if (pixelRepresentation == 1) -signedOffset else 0
    val maximum = if (pixelRepresentation == 1) signedOffset - 1 else mask
    val range = (maximum - minimum).coerceAtLeast(1)
    val bytesPerSample = bitsAllocated / 8

    for (y in 0 until outputRows) {
        val sourceY = (y.toLong() * rows / outputRows).toInt().coerceAtMost(rows - 1)
        for (x in 0 until outputColumns) {
            val sourceX = (x.toLong() * columns / outputColumns).toInt().coerceAtMost(columns - 1)
            val sampleIndex = sourceY * columns + sourceX
            val byteIndex = sampleIndex * bytesPerSample
            val raw = if (bitsAllocated == 8) {
                pixelBytes[byteIndex].toInt() and 0xff
            } else {
                (pixelBytes[byteIndex].toInt() and 0xff) or
                    ((pixelBytes[byteIndex + 1].toInt() and 0xff) shl 8)
            }
            val stored = raw and mask
            val sample = if (pixelRepresentation == 1 && (stored and signedOffset) != 0) {
                stored - (1 shl bitsStored)
            } else stored
            var gray = (((sample - minimum).toLong() * 255L) / range).toInt().coerceIn(0, 255)
            if (photometricInterpretation == "MONOCHROME1") gray = 255 - gray
            output[y * outputColumns + x] =
                (0xff shl 24) or (gray shl 16) or (gray shl 8) or gray
        }
    }

    return Bitmap.createBitmap(outputColumns, outputRows, Bitmap.Config.ARGB_8888).also {
        it.setPixels(output, 0, outputColumns, 0, 0, outputColumns, outputRows)
    }
}
