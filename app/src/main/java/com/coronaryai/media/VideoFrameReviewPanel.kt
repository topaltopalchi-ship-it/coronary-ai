package com.coronaryai.media

import android.graphics.Bitmap
import android.net.Uri
import java.io.File
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.coronaryai.camera.CapturedFrame
import com.coronaryai.imaging.ImageQualityAnalyzer
import com.coronaryai.imaging.ImageQualityMetrics
import com.coronaryai.imaging.TemporalFrameChangeAnalyzer
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

private data class VideoFrameThumbnail(
    val timestampMs: Long,
    val bitmap: Bitmap,
    val quality: ImageQualityMetrics
)

@Composable
fun VideoFrameReviewPanel(
    uri: Uri? = null,
    encryptedFile: File? = null,
    onFrameSelected: (CapturedFrame) -> Unit
) {
    require((uri == null) xor (encryptedFile == null)) {
        "Exactly one video source must be provided."
    }
    val context = LocalContext.current
    val mainExecutor = remember(context) { ContextCompat.getMainExecutor(context) }
    val worker = remember { Executors.newSingleThreadExecutor() }
    val extractor = remember { VideoFrameExtractor() }
    val thumbnails = remember { mutableStateListOf<VideoFrameThumbnail>() }
    val active = remember { AtomicBoolean(true) }
    val latestOnFrameSelected by rememberUpdatedState(onFrameSelected)
    var extracting by remember { mutableStateOf(false) }
    var selecting by remember { mutableStateOf(false) }
    var selectedTimestampMs by remember { mutableStateOf<Long?>(null) }
    var status by remember { mutableStateOf("برای مرور ویدئو، استخراج فریم‌ها را آغاز کنید. فایل‌های ضبط‌شده درون برنامه رمزگذاری‌شده‌اند.") }

    DisposableEffect(worker) {
        active.set(true)
        onDispose {
            active.set(false)
            worker.shutdownNow()
            thumbnails.forEach { if (!it.bitmap.isRecycled) it.bitmap.recycle() }
            thumbnails.clear()
        }
    }

    ElevatedCard {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("مرور فریم‌های ویدئوی آنژیو", style = MaterialTheme.typography.titleLarge)
            Text(
                "نمونه‌برداری پیش‌فرض هر ۰٫۵ ثانیه؛ در ویدئوهای طولانی فاصله به‌صورت خودکار بیشتر می‌شود تا کل ویدئو پوشش داده شود. حداکثر ۱۲۰ فریم؛ حداکثر ۲۴ تصویر کوچک برای انتخاب.",
                style = MaterialTheme.typography.bodySmall
            )
            Text(
                "هشدار مهم: چرخش فریم‌های استخراج‌شده از ویدئو هنوز روی گوشی‌ها و کدک‌های مختلف اعتبارسنجی نشده است. تا زمان تأیید جهت تصویر، از فریم ویدئو برای اندازه‌گیری میلی‌متری قطر رگ یا تنگی استفاده نکنید.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error
            )
            Button(
                enabled = !extracting && !selecting,
                onClick = {
                    thumbnails.forEach { if (!it.bitmap.isRecycled) it.bitmap.recycle() }
                    thumbnails.clear()
                    selectedTimestampMs = null
                    extracting = true
                    status = "در حال استخراج فریم‌ها..."
                    worker.execute {
                        val collected = mutableListOf<VideoFrameThumbnail>()
                        var decodedCount = 0
                        var previousLuminance: IntArray? = null
                        var totalTemporalChange = 0.0
                        var maximumTemporalChange = 0.0
                        var comparedFrames = 0
                        try {
                            val onFrame: (Long, Bitmap) -> Boolean = { timestamp, frame ->
                                val currentIndex = decodedCount++
                                val currentLuminance = TemporalFrameChangeAnalyzer.sampleLuminance(frame)
                                previousLuminance?.let { previous ->
                                    val change = TemporalFrameChangeAnalyzer.meanAbsoluteDifference(previous, currentLuminance)
                                    totalTemporalChange += change
                                    maximumTemporalChange = maxOf(maximumTemporalChange, change)
                                    comparedFrames++
                                }
                                previousLuminance = currentLuminance
                                if (currentIndex % 5 == 0 && collected.size < 24) {
                                    // Analyze the live decoded frame before the extractor recycles it.
                                    // The analyzer samples at most 512 pixels per side and allocates no full-size copy.
                                    val quality = ImageQualityAnalyzer.analyze(frame)
                                    val scale = minOf(
                                        320.0 / frame.width,
                                        320.0 / frame.height,
                                        1.0
                                    )
                                    val width = (frame.width * scale).roundToInt().coerceAtLeast(1)
                                    val height = (frame.height * scale).roundToInt().coerceAtLeast(1)
                                    val scaledBitmap = Bitmap.createScaledBitmap(frame, width, height, true)
                                    // createScaledBitmap may return the source when dimensions are unchanged.
                                    // Keep a distinct thumbnail because the extractor recycles its source frame.
                                    val thumbnailBitmap = if (scaledBitmap === frame) {
                                        frame.copy(Bitmap.Config.ARGB_8888, false)
                                            ?: throw IllegalStateException("ساخت پیش‌نمایش فریم ناموفق بود.")
                                    } else {
                                        scaledBitmap
                                    }
                                    collected += VideoFrameThumbnail(
                                        timestampMs = timestamp,
                                        bitmap = thumbnailBitmap,
                                        quality = quality
                                    )
                                }
                                active.get()
                            }
                            val result = if (encryptedFile != null) {
                                extractor.extract(
                                    EncryptedMediaStore.openDataSource(encryptedFile),
                                    VideoFrameSamplingPlan.DEFAULT_INTERVAL_MS,
                                    VideoFrameSamplingPlan.DEFAULT_MAX_FRAMES,
                                    onFrame
                                )
                            } else {
                                extractor.extract(
                                    context,
                                    requireNotNull(uri),
                                    VideoFrameSamplingPlan.DEFAULT_INTERVAL_MS,
                                    VideoFrameSamplingPlan.DEFAULT_MAX_FRAMES,
                                    onFrame
                                )
                            }
                            mainExecutor.execute {
                                if (active.get()) {
                                    thumbnails.addAll(collected)
                                    extracting = false
                                    val averageChange = if (comparedFrames == 0) 0.0 else totalTemporalChange / comparedFrames
                                    status = "مدت ویدئو: ${result.durationMs / 1000} ثانیه؛ فاصله نمونه‌برداری: ${result.effectiveIntervalMs} میلی‌ثانیه؛ ${result.framesDelivered} فریم بررسی شد؛ ${collected.size} تصویر کوچک آماده است. تغییر متوسط بین فریم‌ها: ${String.format(Locale.US, "%.3f", averageChange)}؛ بیشینه: ${String.format(Locale.US, "%.3f", maximumTemporalChange)}. این شاخص حرکت، تغییر صحنه و ضربان را از هم تفکیک نمی‌کند."
                                } else {
                                    collected.forEach { if (!it.bitmap.isRecycled) it.bitmap.recycle() }
                                }
                            }
                        } catch (error: Exception) {
                            collected.forEach { if (!it.bitmap.isRecycled) it.bitmap.recycle() }
                            try {
                                mainExecutor.execute {
                                    if (active.get()) {
                                        extracting = false
                                        status = "استخراج فریم ناموفق بود: ${error.localizedMessage ?: "خطای فایل یا کدک"}"
                                    }
                                }
                            } catch (_: java.util.concurrent.RejectedExecutionException) {
                                // Screen is already disposed.
                            }
                        }
                    }
                }
            ) { Text("استخراج و مرور فریم‌ها") }

            if (thumbnails.isNotEmpty()) {
                Text("برای انتخاب، روی تصویر کوچک موردنظر بزنید.")
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(thumbnails, key = { it.timestampMs }) { item ->
                        Column(
                            modifier = Modifier
                                .width(116.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .border(
                                    width = if (selectedTimestampMs == item.timestampMs) 2.dp else 1.dp,
                                    color = if (selectedTimestampMs == item.timestampMs) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.outline
                                    },
                                    shape = RoundedCornerShape(10.dp)
                                )
                                .clickable { selectedTimestampMs = item.timestampMs }
                                .padding(5.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Image(
                                bitmap = item.bitmap.asImageBitmap(),
                                contentDescription = "پیش‌نمایش فریم در ${item.timestampMs} میلی‌ثانیه",
                                modifier = Modifier.fillMaxWidth().height(76.dp)
                            )
                            Text("${item.timestampMs / 1000.0} ثانیه", style = MaterialTheme.typography.labelSmall)
                            val qualityWarnings = buildList {
                                if (item.quality.possibleLowContrast) add("کنتراست پایین")
                                if (item.quality.possibleGlare) add("نور/بازتاب زیاد")
                                if (item.quality.possibleBlur) add("احتمال تاری")
                            }
                            Text(
                                if (qualityWarnings.isEmpty()) "هشدار واضحی نیست" else qualityWarnings.joinToString("، "),
                                style = MaterialTheme.typography.labelSmall,
                                color = if (qualityWarnings.isEmpty()) MaterialTheme.colorScheme.secondary
                                else MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
                Button(
                    enabled = selectedTimestampMs != null && !selecting && !extracting,
                    onClick = {
                        val timestamp = selectedTimestampMs ?: return@Button
                        selecting = true
                        status = "در حال خواندن فریم کامل..."
                        worker.execute {
                            var fullFrame: Bitmap? = null
                            try {
                                val bitmap = if (encryptedFile != null) {
                                    extractor.extractAt(
                                        EncryptedMediaStore.openDataSource(encryptedFile),
                                        timestamp
                                    )
                                } else {
                                    extractor.extractAt(context, requireNotNull(uri), timestamp)
                                } ?: throw IllegalStateException("فریم انتخاب‌شده از ویدئو خوانده نشد.")
                                fullFrame = bitmap
                                mainExecutor.execute {
                                    if (active.get()) {
                                        try {
                                            latestOnFrameSelected(
                                                CapturedFrame(
                                                    id = "video-frame-$timestamp",
                                                    width = bitmap.width,
                                                    height = bitmap.height,
                                                    rotationDegrees = 0,
                                                    timestampNanos = timestamp * 1_000_000L,
                                                    bitmap = bitmap,
                                                    quantitativeMeasurementAllowed = false
                                                )
                                            )
                                            selecting = false
                                            status = "فریم کامل انتخاب شد؛ خط‌کش پیکسلی در دسترس است، اما کالیبراسیون میلی‌متری تا اعتبارسنجی چرخش غیرفعال می‌ماند."
                                            fullFrame = null
                                        } catch (error: Exception) {
                                            if (!bitmap.isRecycled) bitmap.recycle()
                                            selecting = false
                                            status = "تحویل فریم ناموفق بود: ${error.localizedMessage ?: "خطای ناشناخته"}"
                                        }
                                    } else if (!bitmap.isRecycled) {
                                        bitmap.recycle()
                                    }
                                }
                            } catch (error: Exception) {
                                fullFrame?.let { if (!it.isRecycled) it.recycle() }
                                try {
                                    mainExecutor.execute {
                                        if (active.get()) {
                                            selecting = false
                                            status = "خواندن فریم کامل ناموفق بود: ${error.localizedMessage ?: "خطای فایل"}"
                                        }
                                    }
                                } catch (_: java.util.concurrent.RejectedExecutionException) {
                                    // Screen is already disposed.
                                }
                            }
                        }
                    }
                ) { Text("استفاده از فریم انتخاب‌شده") }
            }
            Text(status, style = MaterialTheme.typography.bodySmall)
            Text(
                "انتخاب فریم فقط تصویر را برای کالیبراسیون دستی آماده می‌کند؛ تشخیص ضایعه یا اندازه‌گیری خودکار هنوز انجام نمی‌شود.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error
            )
        }
    }
}
