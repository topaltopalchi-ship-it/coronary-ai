package com.coronaryai

import android.os.Bundle
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import com.coronaryai.camera.CameraCapturePanel
import com.coronaryai.camera.CapturedFrame
import com.coronaryai.imaging.ImageQualityReviewPanel
import com.coronaryai.imaging.LocalModelPackageInstallPanel
import com.coronaryai.imaging.FrameProvenance
import com.coronaryai.imaging.OfflineFrameAnalysisCoordinator
import com.coronaryai.imaging.OfflineSegmentationPipeline
import com.coronaryai.imaging.OfflineSequenceAnalysisCoordinator
import com.coronaryai.imaging.SequenceFrameInput
import com.coronaryai.media.LocalMediaAsset
import com.coronaryai.media.LocalImageReviewPanel
import com.coronaryai.media.DicomMetadataReviewPanel
import com.coronaryai.media.DicomNativeFramePreviewPanel
import com.coronaryai.media.MediaImportPanel
import com.coronaryai.media.EncryptedVideoSequenceAnalyzer
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        cacheDir.listFiles()
            ?.filter { it.name.startsWith("angiography-") && it.extension in setOf("mp4", "cae", "partial") }
            ?.forEach { it.delete() }
        setContent { CoronaryAiApp() }
    }
}

@Composable
private fun CoronaryAiApp() {
    MaterialTheme(colorScheme = darkColorScheme()) {
        val context = LocalContext.current
        var latestCapturedFrame by remember { mutableStateOf<CapturedFrame?>(null) }
        var latestImportedMedia by remember { mutableStateOf<LocalMediaAsset?>(null) }
        var latestRecordedVideo by remember { mutableStateOf<File?>(null) }
        var sequenceCoordinator by remember { mutableStateOf<OfflineSequenceAnalysisCoordinator?>(null) }
        var frameAnalysisStatus by remember { mutableStateOf("پس از بارگذاری یک بسته مدل محلی، تحلیل فنی فریم فعال می‌شود.") }
        var isFrameAnalyzing by remember { mutableStateOf(false) }
        var isVideoSequenceAnalyzing by remember { mutableStateOf(false) }
        var videoSequenceStatus by remember { mutableStateOf("پس از بارگذاری مدل پژوهشی، تحلیل چندفریمی ویدئوی رمزگذاری‌شده فعال می‌شود.") }
        val scope = rememberCoroutineScope()

        DisposableEffect(sequenceCoordinator) {
            onDispose { sequenceCoordinator?.close() }
        }

        DisposableEffect(latestRecordedVideo) {
            onDispose { latestRecordedVideo?.delete() }
        }

        LaunchedEffect(latestImportedMedia, sequenceCoordinator) {
            val asset = latestImportedMedia
            val coordinator = sequenceCoordinator
            if (asset != null && asset.isVideo && coordinator != null) {
                isVideoSequenceAnalyzing = true
                videoSequenceStatus = "ویدئوی انتخاب‌شده به‌صورت خودکار در حال نمونه‌برداری و تحلیل است..."
                try {
                    val result = withContext(Dispatchers.Default) {
                        EncryptedVideoSequenceAnalyzer().analyzeLocal(
                            context = context,
                            uri = asset.uri,
                            sourceId = asset.displayName,
                            coordinator = coordinator,
                            maxFrames = 12
                        )
                    }
                    val analysis = result.analysis
                    videoSequenceStatus = "استخراج خودکار: ${result.extraction.framesDelivered} فریم؛ عبور از مسیر استنتاج: ${analysis.analyzedFrames.size} فریم؛ وضعیت چندنما: ${analysis.multiViewReadiness.status}. خروجی پژوهشی است."
                } catch (failure: Exception) {
                    videoSequenceStatus = "تحلیل خودکار ویدئو انجام نشد: " + (failure.message ?: "خطای نامشخص")
                } finally {
                    isVideoSequenceAnalyzing = false
                }
            }
        }

        Scaffold { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Text("CORONARY AI", style = MaterialTheme.typography.headlineMedium)
                Text(
                    "سامانه دریافت و تحلیل آفلاین آنژیوگرافی",
                    style = MaterialTheme.typography.titleMedium
                )
                Text(
                    "اندازه‌گیری دستی قطر و تنگی از این نسخه حذف شده است. هدف نسخه‌های بعدی، تحلیل خودکار تصویر با مدل هوش مصنوعی محلی است.",
                    style = MaterialTheme.typography.bodyMedium
                )

                ElevatedCard {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("پروفایل دریافت مستقیم", style = MaterialTheme.typography.titleMedium)
                        Text("دستگاه هدف: Philips AlluraClarity")
                        Text("روش دریافت: دوربین پشت گوشی روبه‌روی مانیتور دستگاه")
                        Text(
                            "تصویر دوربین از مانیتور، ویدئوی اصلی DICOM دستگاه نیست. به‌علت پرسپکتیو، بزرگ‌نمایی و نبود مقیاس معتبر، اندازه‌گیری میلی‌متری و درصد تنگی از این ورودی غیرفعال است.",
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }

                CameraCapturePanel(
                    onFrameCaptured = { frame ->
                        latestImportedMedia = null
                        latestRecordedVideo = null
                        // Optical monitor capture has no validated pixel-to-millimetre calibration.
                        latestCapturedFrame = frame.copy(quantitativeMeasurementAllowed = false)
                    },
                    onVideoRecorded = { videoFile ->
                        latestImportedMedia = null
                        latestCapturedFrame = null
                        latestRecordedVideo = videoFile
                    }
                )

                LocalModelPackageInstallPanel(onRuntimeLoaded = { runtime, descriptor ->
                    if (sequenceCoordinator == null) {
                        sequenceCoordinator = OfflineSequenceAnalysisCoordinator(
                            frameCoordinator = OfflineFrameAnalysisCoordinator(
                                pipeline = OfflineSegmentationPipeline(runtime),
                                inputWidth = descriptor.inputWidth,
                                inputHeight = descriptor.inputHeight
                            )
                        )
                        frameAnalysisStatus = "موتور محلی به مسیر مشترک تحلیل فریم متصل شد؛ خروجی صرفاً پژوهشی است."
                    }
                })

                MediaImportPanel { asset ->
                    latestImportedMedia = asset
                    latestRecordedVideo = null
                    latestCapturedFrame = null
                }

                latestRecordedVideo?.let { video ->
                    Text(
                        "ویدئوی رمزگذاری‌شده آماده بازبینی فریم: ${video.name} | ${video.length() / 1024} KB",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Button(
                        enabled = sequenceCoordinator != null && !isVideoSequenceAnalyzing,
                        onClick = {
                            val coordinator = sequenceCoordinator ?: return@Button
                            isVideoSequenceAnalyzing = true
                            videoSequenceStatus = "در حال استخراج و تحلیل حداکثر ۱۲ فریم منتخب..."
                            scope.launch {
                                try {
                                    val result = withContext(Dispatchers.Default) {
                                        EncryptedVideoSequenceAnalyzer().analyze(
                                            encryptedFile = video,
                                            sourceId = video.name,
                                            coordinator = coordinator,
                                            viewIdentifier = "unspecified",
                                            acquisitionAngleDegrees = null,
                                            maxFrames = 12
                                        )
                                    }
                                    val analysis = result.analysis
                                    val usable = analysis.qualityAssessments.count { it.usableForReview }
                                    videoSequenceStatus = "فریم استخراج‌شده: " + result.extraction.framesDelivered +
                                        "؛ فریم قابل بازبینی کیفیتی: " + usable +
                                        "؛ فریم‌های عبورکرده از مسیر استنتاج: " + analysis.analyzedFrames.size +
                                        "؛ وضعیت چندنما: " + analysis.multiViewReadiness.status +
                                        ". این نتیجه پژوهشی است و تشخیص یا اندازه‌گیری بالینی نیست."
                                } catch (failure: Exception) {
                                    videoSequenceStatus = "تحلیل توالی انجام نشد: " + (failure.message ?: "خطای نامشخص")
                                } finally {
                                    isVideoSequenceAnalyzing = false
                                }
                            }
                        }
                    ) {
                        Text(if (isVideoSequenceAnalyzing) "در حال تحلیل توالی..." else "تحلیل چندفریمی ویدئو با موتور آفلاین")
                    }
                    Text(videoSequenceStatus, style = MaterialTheme.typography.bodySmall)
                    key(video.absolutePath) {
                        VideoFrameReviewPanel(encryptedFile = video) { selectedFrame ->
                            latestCapturedFrame = selectedFrame
                        }
                    }
                }

                latestImportedMedia?.let { asset ->
                    Text(
                        "فایل انتخاب‌شده: ${asset.displayName}",
                        style = MaterialTheme.typography.bodySmall
                    )
                    when {
                        asset.isVideo -> {
                            ElevatedCard {
                                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text("تحلیل خودکار ویدئوی محلی", style = MaterialTheme.typography.titleMedium)
                                    Text(videoSequenceStatus, style = MaterialTheme.typography.bodySmall)
                                    if (sequenceCoordinator == null) {
                                        Text("پس از بارگذاری بسته مدل پژوهشی محلی، همین ویدئو به‌طور خودکار تحلیل می‌شود.")
                                    }
                                }
                            }
                        }
                        asset.isDicom -> key(asset.uri) {
                            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                DicomMetadataReviewPanel(uri = asset.uri)
                                DicomNativeFramePreviewPanel(uri = asset.uri) { dicomFrames ->
                                    val coordinator = sequenceCoordinator
                                    if (coordinator == null) {
                                        dicomFrames.forEach { if (!it.bitmap.isRecycled) it.bitmap.recycle() }
                                        frameAnalysisStatus = "فریم‌های DICOM استخراج شدند؛ برای تحلیل خودکار ابتدا بسته مدل پژوهشی محلی را بارگذاری کنید."
                                    } else {
                                        isFrameAnalyzing = true
                                        frameAnalysisStatus = "فریم‌های نمونه DICOM به‌صورت خودکار به موتور تحلیل ارسال شدند..."
                                        scope.launch {
                                            try {
                                                val result = withContext(Dispatchers.Default) {
                                                    coordinator.analyze(dicomFrames.map { frame ->
                                                        SequenceFrameInput(
                                                            bitmap = frame.bitmap,
                                                            provenance = FrameProvenance(
                                                                sourceId = asset.displayName,
                                                                frameIndex = frame.sourceFrameIndex ?: 0L,
                                                                timestampMillis = frame.sourceTimestampMillis ?: 0L,
                                                                sourceKind = frame.sourceKind,
                                                                viewIdentifier = frame.sourceViewIdentifier ?: "DICOM-UNSPECIFIED",
                                                                acquisitionAngleDegrees = frame.sourcePrimaryAngleDegrees,
                                                                acquisitionSecondaryAngleDegrees = frame.sourceSecondaryAngleDegrees,
                                                                originalWidth = frame.width,
                                                                originalHeight = frame.height,
                                                                rotationDegrees = frame.rotationDegrees
                                                            )
                                                        )
                                                    })
                                                }
                                                frameAnalysisStatus = "تحلیل خودکار نمونه‌های DICOM انجام شد؛ فریم‌های تحلیل‌شده: ${result.analyzedFrames.size}؛ وضعیت چندنما: ${result.multiViewReadiness.status}. خروجی پژوهشی و غیرتشخیصی است."
                                            } catch (failure: Exception) {
                                                frameAnalysisStatus = "تحلیل خودکار DICOM انجام نشد: " + (failure.message ?: "خطای نامشخص")
                                            } finally {
                                                dicomFrames.forEach { if (!it.bitmap.isRecycled) it.bitmap.recycle() }
                                                isFrameAnalyzing = false
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        else -> key(asset.uri) {
                            LocalImageReviewPanel(uri = asset.uri) { selectedFrame ->
                                latestCapturedFrame = selectedFrame.copy(quantitativeMeasurementAllowed = false)
                            }
                        }
                    }
                }

                latestCapturedFrame?.let { frame ->
                    DisposableEffect(frame.bitmap) {
                        onDispose {
                            if (!frame.bitmap.isRecycled) frame.bitmap.recycle()
                        }
                    }
                    Text("فریم دریافت شد: ${frame.width} × ${frame.height}px")
                    Text("شناسه فریم: ${frame.id}", style = MaterialTheme.typography.bodySmall)
                    if (!frame.quantitativeMeasurementAllowed) {
                        Text(
                            "اندازه‌گیری کمی و میلی‌متری برای این فریم مجاز نیست؛ فقط بازبینی تصویری و کنترل کیفیت فنی انجام می‌شود.",
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    Image(
                        bitmap = frame.bitmap.asImageBitmap(),
                        contentDescription = "فریم دریافت‌شده از آنژیوگرافی",
                        modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp),
                        contentScale = ContentScale.Fit
                    )
                    ImageQualityReviewPanel(bitmap = frame.bitmap)
                    Button(
                        enabled = sequenceCoordinator != null && !isFrameAnalyzing,
                        onClick = {
                            val coordinator = sequenceCoordinator ?: return@Button
                            val ownedBitmap = frame.bitmap.copy(Bitmap.Config.ARGB_8888, false)
                            if (ownedBitmap == null) {
                                frameAnalysisStatus = "کپی امن فریم برای تحلیل ناموفق بود."
                                return@Button
                            }
                            isFrameAnalyzing = true
                            frameAnalysisStatus = "در حال اجرای استنتاج فنی محلی..."
                            scope.launch {
                                try {
                                    val result = withContext(Dispatchers.Default) {
                                        coordinator.analyze(
                                            listOf(
                                                SequenceFrameInput(
                                                    bitmap = ownedBitmap,
                                                    provenance = FrameProvenance(
                                                        sourceId = frame.id,
                                                        frameIndex = frame.sourceFrameIndex ?: 0L,
                                                        timestampMillis = frame.sourceTimestampMillis
                                                            ?: frame.timestampNanos / 1_000_000L,
                                                        sourceKind = frame.sourceKind,
                                                        viewIdentifier = frame.sourceViewIdentifier
                                                            ?: "unspecified",
                                                        acquisitionAngleDegrees = frame.sourcePrimaryAngleDegrees,
                                                        acquisitionSecondaryAngleDegrees = frame.sourceSecondaryAngleDegrees,
                                                        originalWidth = frame.width,
                                                        originalHeight = frame.height,
                                                        rotationDegrees = frame.rotationDegrees
                                                    )
                                                )
                                            )
                                        )
                                    }
                                    val inference = result.analyzedFrames.firstOrNull()?.analysis?.inference
                                    frameAnalysisStatus = if (inference == null) {
                                        "فریمی برای استنتاج انتخاب نشد؛ کنترل کیفیت یا ورودی مدل را بررسی کنید."
                                    } else {
                                        "وضعیت استنتاج: " + inference.status +
                                            "؛ شناسه مدل: " + (inference.modelId ?: "نامشخص") +
                                            "؛ شکل خروجی خام: " + inference.outputShape.joinToString("×") +
                                            ". این خروجی هنوز تفسیر عروقی یا تشخیصی ندارد."
                                    }
                                } catch (failure: Exception) {
                                    frameAnalysisStatus = "تحلیل فنی انجام نشد: " + (failure.message ?: "خطای نامشخص")
                                } finally {
                                    if (!ownedBitmap.isRecycled) ownedBitmap.recycle()
                                    isFrameAnalyzing = false
                                }
                            }
                        }
                    ) {
                        Text(if (isFrameAnalyzing) "در حال تحلیل..." else "اجرای تحلیل فنی با مدل آفلاین")
                    }
                    Text(frameAnalysisStatus, style = MaterialTheme.typography.bodySmall)
                }

                ElevatedCard {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("مراحل بعدی توسعه", style = MaterialTheme.typography.titleLarge)
                        Text("• تشخیص خودکار عروق کرونری و شاخه‌های LAD، LCX و RCA")
                        Text("• جداسازی مسیر عروق و شناسایی نواحی مشکوک به ضایعه")
                        Text("• اندازه‌گیری خودکار و برآورد درصد تنگی با مدل محلی")
                        Text("• تحلیل ناهنجاری‌ها و تولید گزارش تخصصی")
                        Text("• پیشنهاد گزینه‌ها و استراتژی مداخله برای بازبینی پزشک")
                    }
                }
                Surface(color = MaterialTheme.colorScheme.errorContainer, shape = MaterialTheme.shapes.medium) {
                    Text(
                        "در این نسخه تحلیل تشخیصی خودکار هنوز فعال نیست. تا زمان تهیه مدل معتبر و اعتبارسنجی بالینی، خروجی تشخیصی یا توصیه درمانی ارائه نمی‌شود.",
                        Modifier.padding(14.dp),
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                }
                Text("ورود و پردازش فایل‌ها به‌صورت محلی؛ بدون ارسال تصاویر بیمار به سرویس ابری", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
