package com.coronaryai.media

import android.graphics.Bitmap
import android.net.Uri
import com.coronaryai.camera.CapturedFrame
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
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
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Local-only preview bridge: bounded metadata parse -> native Pixel Data reader -> display bitmaps.
 * This is a technical decode preview, not coronary segmentation, QCA, or clinical interpretation.
 */
private data class DicomFramePreview(val frameIndex: Int, val bitmap: Bitmap)

@Composable
fun DicomNativeFramePreviewPanel(uri: Uri, onFramesExtracted: (List<CapturedFrame>) -> Unit = {}) {
    val context = LocalContext.current
    val mainExecutor = remember(context) { ContextCompat.getMainExecutor(context) }
    val worker = remember(uri) { Executors.newSingleThreadExecutor() }
    val active = remember(uri) { AtomicBoolean(true) }
    var loading by remember(uri) { mutableStateOf(false) }
    var status by remember(uri) { mutableStateOf<String?>(null) }
    var previews by remember(uri) { mutableStateOf<List<DicomFramePreview>>(emptyList()) }
    var sourceMetadata by remember(uri) { mutableStateOf<DicomCineMetadata?>(null) }

    DisposableEffect(worker) {
        active.set(true)
        onDispose {
            active.set(false)
            worker.shutdownNow()
        }
    }
    DisposableEffect(previews) {
        onDispose { previews.forEach { if (!it.bitmap.isRecycled) it.bitmap.recycle() } }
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
            LaunchedEffect(uri) {
                    loading = true
                    status = "در حال خواندن خودکار متادیتا و استخراج فریم‌ها..."
                    worker.execute {
                        val generated = mutableListOf<DicomFramePreview>()
                        var parsedMetadata: DicomCineMetadata? = null
                        val outcome = try {
                            val parsed = context.contentResolver.openInputStream(uri)?.use { input ->
                                DicomXaStreamMetadataReader.read(input)
                            } ?: throw IllegalStateException("فایل محلی قابل خواندن نیست.")
                            require(parsed.supported && parsed.metadata != null && parsed.pixelDataLocation != null) {
                                parsed.warnings.joinToString(" ").ifBlank { "متادیتا یا محل Pixel Data قابل خواندن نیست." }
                            }
                            val metadata = parsed.metadata!!
                            parsedMetadata = metadata
                            val validation = metadata.validate()
                            require(validation.structurallyValid) {
                                validation.warnings.joinToString(" ").ifBlank { "متادیتای DICOM معتبر نیست." }
                            }
                            require(metadata.numberOfFrames > 0) { "DICOM cine contains no frames." }
                            val sampleCount = minOf(12, metadata.numberOfFrames)
                            val indices = (0 until sampleCount).map { sample ->
                                if (sampleCount == 1) 0
                                else sample * (metadata.numberOfFrames - 1) / (sampleCount - 1)
                            }.toSet()
                            AndroidDicomFrameSource(context.contentResolver).extractSelectedFrames(
                                uri = uri,
                                metadata = metadata,
                                pixelData = parsed.pixelDataLocation!!,
                                selectedFrameIndices = indices
                            ) { frame ->
                                generated += DicomFramePreview(frame.index, frame.toDisplayBitmap(metadata))
                            }
                            "استخراج ${generated.size} فریم نمونه با موفقیت انجام شد. این فقط رمزگشایی فنی پیکسل‌هاست."
                        } catch (error: Exception) {
                            generated.forEach { if (!it.bitmap.isRecycled) it.bitmap.recycle() }
                            generated.clear()
                            "استخراج انجام نشد: ${error.localizedMessage ?: "ساختار یا فرمت فایل پشتیبانی نمی‌شود."}"
                        }
                        mainExecutor.execute {
                            if (active.get()) {
                                previews = generated.toList()
                                sourceMetadata = parsedMetadata
                                status = outcome
                                loading = false
                                if (generated.isNotEmpty() && parsedMetadata != null) {
                                    val metadata = parsedMetadata!!
                                    val ownedFrames = mutableListOf<CapturedFrame>()
                                    try {
                                        generated.forEach { preview ->
                                            val ownedCopy = preview.bitmap.copy(Bitmap.Config.ARGB_8888, false)
                                                ?: throw IllegalStateException("کپی فریم DICOM برای موتور تحلیل ناموفق بود.")
                                            val sourceView = "DICOM-P${metadata.primaryAngleDegrees ?: "NA"}-S${metadata.secondaryAngleDegrees ?: "NA"}"
                                            val timestamp = metadata.frameTimestampMillis(preview.frameIndex)
                                            ownedFrames += CapturedFrame(
                                                id = "dicom-frame-${preview.frameIndex}",
                                                width = ownedCopy.width,
                                                height = ownedCopy.height,
                                                rotationDegrees = 0,
                                                timestampNanos = null,
                                                bitmap = ownedCopy,
                                                quantitativeMeasurementAllowed = false,
                                                sourceFrameIndex = preview.frameIndex.toLong(),
                                                sourceTimestampMillis = timestamp,
                                                sourcePrimaryAngleDegrees = metadata.primaryAngleDegrees,
                                                sourceSecondaryAngleDegrees = metadata.secondaryAngleDegrees,
                                                sourceViewIdentifier = sourceView,
                                                sourceKind = "DICOM"
                                            )
                                        }
                                        // Ownership transfers to the callback only after all frame copies succeed.
                                        onFramesExtracted(ownedFrames.toList())
                                    } catch (error: Exception) {
                                        ownedFrames.forEach { if (!it.bitmap.isRecycled) it.bitmap.recycle() }
                                        status = "ارسال فریم‌ها به موتور تحلیل انجام نشد: ${error.localizedMessage ?: "خطای نامشخص"}"
                                    }
                                }
                            } else {
                                generated.forEach { if (!it.bitmap.isRecycled) it.bitmap.recycle() }
                            }
                        }
                    }
            }

            status?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
            previews.forEach { preview ->
                val bitmap = preview.bitmap
                val metadata = sourceMetadata
                val frameTime = metadata?.frameTimestampMillis(preview.frameIndex)
                Text("فریم DICOM شماره ${preview.frameIndex + 1}", style = MaterialTheme.typography.labelLarge)
                Text(
                    "زمان منبع: ${frameTime?.let { "$it ms" } ?: "در فایل موجود نیست"}؛ " +
                        "Primary: ${metadata?.primaryAngleDegrees ?: "ناموجود"}°؛ " +
                        "Secondary: ${metadata?.secondaryAngleDegrees ?: "ناموجود"}°",
                    style = MaterialTheme.typography.bodySmall
                )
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

private fun DicomNativeFrameReader.Frame.toDisplayBitmap(metadata: DicomCineMetadata): Bitmap {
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

    require(!metadata.modalityLutSequencePresent) { "Modality LUT Sequence is not supported by this preview renderer." }
    require(!metadata.voiLutSequencePresent) { "VOI LUT Sequence is not supported by this preview renderer." }
    val bytesPerSample = bitsAllocated / 8
    val minStored = if (pixelRepresentation == 1) -(1 shl (bitsStored - 1)) else 0
    val maxStored = if (pixelRepresentation == 1) (1 shl (bitsStored - 1)) - 1 else (1 shl bitsStored) - 1
    val output = IntArray(pixelCount.toInt())
    for (y in 0 until outputRows) {
        val sourceY = (y.toLong() * rows / outputRows).toInt().coerceAtMost(rows - 1)
        for (x in 0 until outputColumns) {
            val sourceX = (x.toLong() * columns / outputColumns).toInt().coerceAtMost(columns - 1)
            val sampleIndex = sourceY * columns + sourceX
            val byteIndex = sampleIndex * bytesPerSample
            val raw = if (bitsAllocated == 8) pixelBytes[byteIndex].toInt() and 0xff else
                (pixelBytes[byteIndex].toInt() and 0xff) or ((pixelBytes[byteIndex + 1].toInt() and 0xff) shl 8)
            val stored = raw and ((1 shl bitsStored) - 1)
            val sample = if (pixelRepresentation == 1 && (stored and (1 shl (bitsStored - 1))) != 0)
                stored - (1 shl bitsStored) else stored
            output[y * outputColumns + x] = DicomGrayscaleTransform.toGray(
                sample, minStored, maxStored, metadata, photometricInterpretation == "MONOCHROME1"
            )
        }
    }

    return Bitmap.createBitmap(outputColumns, outputRows, Bitmap.Config.ARGB_8888).also {
        it.setPixels(output, 0, outputColumns, 0, 0, outputColumns, outputRows)
    }
}
