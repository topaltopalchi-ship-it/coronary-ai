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
import com.coronaryai.camera.DicomFrameBatch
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
import com.coronaryai.domain.CaseReportDraft
import com.coronaryai.domain.ResearchReportDraftFactory
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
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
        var latestImportedDicomFrames by remember { mutableStateOf<DicomFrameBatch?>(null) }
        var latestRecordedVideo by remember { mutableStateOf<File?>(null) }
        var sequenceCoordinator by remember { mutableStateOf<OfflineSequenceAnalysisCoordinator?>(null) }
        var frameAnalysisStatus by remember { mutableStateOf("پس از بارگذاری یک بسته مدل محلی، تحلیل فنی فریم فعال می‌شود.") }
        var isFrameAnalyzing by remember { mutableStateOf(false) }
        var isVideoSequenceAnalyzing by remember { mutableStateOf(false) }
        var videoSequenceStatus by remember { mutableStateOf("پس از بارگذاری مدل پژوهشی، تحلیل چندفریمی ویدئوی رمزگذاری‌شده فعال می‌شود.") }
        var researchReportDraft by remember { mutableStateOf<CaseReportDraft?>(null) }
        var analysisGeneration by remember { mutableIntStateOf(0) }
        val scope = rememberCoroutineScope()

        DisposableEffect(sequenceCoordinator) {
            onDispose { sequenceCoordinator?.close() }
        }

        LaunchedEffect(latestCapturedFrame, sequenceCoordinator) {
            val generation = analysisGeneration
            val frame = latestCapturedFrame ?: return@LaunchedEffect
            val coordinator = sequenceCoordinator ?: return@LaunchedEffect
            val ownedBitmap = frame.bitmap.copy(Bitmap.Config.ARGB_8888, false)
            if (ownedBitmap == null) {
                frameAnalysisStatus = "کپی امن فریم برای تحلیل ناموفق بود."
                return@LaunchedEffect
            }
            isFrameAnalyzing = true
            frameAnalysisStatus = "فریم به‌صورت خودکار برای تحلیل فنی محلی ارسال شد..."
            try {
                val result = withContext(Dispatchers.Default) {
                    val analysisContext = currentCoroutineContext()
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
                                    viewIdentifier = frame.sourceViewIdentifier ?: "unspecified",
                                    acquisitionAngleDegrees = frame.sourcePrimaryAngleDegrees,
                                    acquisitionSecondaryAngleDegrees = frame.sourceSecondaryAngleDegrees,
                                    originalWidth = frame.width,
                                    originalHeight = frame.height,
                                    rotationDegrees = frame.rotationDegrees
                                )
                            )
                        ),
                        cancellationCheck = { analysisContext.ensureActive() }
                    )
                }
                currentCoroutineContext().ensureActive()
                val inference = result.analyzedFrames.firstOrNull()?.analysis?.inference
                if (generation == analysisGeneration) researchReportDraft = ResearchReportDraftFactory.create(
                    caseCode = frame.id,
                    createdAt = System.currentTimeMillis().toString(),
                    sequenceStatus = "COMPLETED",
                    qualityGateStatus = result.qualityGateStatus.name,
                    analyzedFrameCount = result.analyzedFrames.size,
                    excludedFrameCount = result.temporalSummary.excludedFrameCount,
                    modelIdentifier = inference?.modelId
                )
                if (generation == analysisGeneration) frameAnalysisStatus = if (inference == null) {
                    "فریمی برای استنتاج انتخاب نشد؛ کنترل کیفیت یا ورودی مدل را بررسی کنید."
                } else {
                    "تحلیل خودکار فنی انجام شد؛ وضعیت استنتاج: ${inference.status}؛ شناسه مدل: ${inference.modelId ?: "نامشخص"}؛ دروازه کیفیت: ${result.qualityGateStatus}. خروجی خام هنوز تفسیر عروقی یا تشخیصی ندارد."
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (generation == analysisGeneration) frameAnalysisStatus = "تحلیل خودکار فریم انجام نشد: " + (failure.message ?: "خطای نامشخص")
            } finally {
                if (!ownedBitmap.isRecycled) ownedBitmap.recycle()
                if (generation == analysisGeneration) isFrameAnalyzing = false
            }
        }

        LaunchedEffect(latestImportedMedia, latestImportedDicomFrames, sequenceCoordinator) {
            val generation = analysisGeneration
            val asset = latestImportedMedia
            val batch = latestImportedDicomFrames
            val coordinator = sequenceCoordinator
            if (asset?.isDicom == true && batch != null && coordinator != null) {
                val lease = batch.acquire()
                val frames = batch.frames
                isFrameAnalyzing = true
                frameAnalysisStatus = "فریم‌های DICOM نگه‌داری‌شده پس از آماده‌شدن مدل، خودکار تحلیل می‌شوند..."
                try {
                    val result = withContext(Dispatchers.Default) {
                        val analysisContext = currentCoroutineContext()
                        coordinator.analyze(frames.map { frame ->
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
                        }, cancellationCheck = { analysisContext.ensureActive() })
                    }
                    currentCoroutineContext().ensureActive()
                    if (generation == analysisGeneration) researchReportDraft = ResearchReportDraftFactory.create(
                        caseCode = asset.displayName,
                        createdAt = System.currentTimeMillis().toString(),
                        sequenceStatus = "COMPLETED",
                        qualityGateStatus = result.qualityGateStatus.name,
                        analyzedFrameCount = result.analyzedFrames.size,
                        excludedFrameCount = result.temporalSummary.excludedFrameCount,
                        modelIdentifier = result.analyzedFrames.firstOrNull()?.analysis?.inference?.modelId
                    )
                    if (generation == analysisGeneration) frameAnalysisStatus = "تحلیل فنی خودکار DICOM: ${result.analyzedFrames.size} فریم؛ دروازه کیفیت: ${result.qualityGateStatus}؛ دلایل حذف: ${result.exclusionCounts}؛ وضعیت چندنما: ${result.multiViewReadiness.status}. کیفیت‌سنجی پژوهشی است و کیفیت تشخیصی را تضمین نمی‌کند."
                } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                    if (generation == analysisGeneration) frameAnalysisStatus = "تحلیل خودکار DICOM انجام نشد: " + (failure.message ?: "خطای نامشخص")
                } finally {
                    lease.close()
                    if (latestImportedDicomFrames === batch) latestImportedDicomFrames = null
                    batch.closeOwner()
                    if (generation == analysisGeneration) isFrameAnalyzing = false
                }
            }
        }

        LaunchedEffect(latestImportedMedia, latestRecordedVideo, sequenceCoordinator) {
            val generation = analysisGeneration
            val asset = latestImportedMedia
            val coordinator = sequenceCoordinator
            val recorded = latestRecordedVideo
            if (coordinator != null && ((asset != null && asset.isVideo) || recorded != null)) {
                isVideoSequenceAnalyzing = true
                videoSequenceStatus = "ویدئو به‌صورت خودکار در حال نمونه‌برداری و تحلیل است..."
                try {
                    val result = withContext(Dispatchers.Default) {
                        val analysisContext = currentCoroutineContext()
                        val cancellationCheck = { analysisContext.ensureActive() }
                        if (recorded != null) {
                            EncryptedVideoSequenceAnalyzer().analyze(
                                encryptedFile = recorded,
                                sourceId = recorded.name,
                                coordinator = coordinator,
                                maxFrames = 12,
                                cancellationCheck = cancellationCheck
                            )
                        } else {
                            EncryptedVideoSequenceAnalyzer().analyzeLocal(
                                context = context,
                                uri = asset!!.uri,
                                sourceId = asset.displayName,
                                coordinator = coordinator,
                                maxFrames = 12,
                                cancellationCheck = cancellationCheck
                            )
                        }
                    }
                    val analysis = result.analysis
                    currentCoroutineContext().ensureActive()
                    if (generation == analysisGeneration) researchReportDraft = ResearchReportDraftFactory.create(
                        caseCode = recorded?.name ?: asset?.displayName ?: "LOCAL-VIDEO-CASE",
                        createdAt = System.currentTimeMillis().toString(),
                        sequenceStatus = "COMPLETED",
                        qualityGateStatus = analysis.qualityGateStatus.name,
                        analyzedFrameCount = analysis.analyzedFrames.size,
                        excludedFrameCount = analysis.temporalSummary.excludedFrameCount,
                        modelIdentifier = analysis.analyzedFrames.firstOrNull()?.analysis?.inference?.modelId
                    )
                    if (generation == analysisGeneration) videoSequenceStatus = "استخراج خودکار: ${result.extraction.framesDelivered} فریم؛ تحلیل فنی: ${analysis.analyzedFrames.size} فریم؛ دروازه کیفیت: ${analysis.qualityGateStatus}؛ دلایل حذف: ${analysis.exclusionCounts}؛ وضعیت چندنما: ${analysis.multiViewReadiness.status}. کیفیت‌سنجی پژوهشی است و کیفیت تشخیصی را تضمین نمی‌کند."
                } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                    if (generation == analysisGeneration) videoSequenceStatus = "تحلیل خودکار ویدئو انجام نشد: " + (failure.message ?: "خطای نامشخص")
                } finally {
                    if (generation == analysisGeneration) isVideoSequenceAnalyzing = false
                    // A replaced recording is deleted only after its analysis coroutine exits.
                    // Cache cleanup on the next launch handles a recording left by app shutdown.
                    if (recorded != null && latestRecordedVideo != recorded) {
                        recorded.delete()
                    }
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
                        analysisGeneration += 1
                        latestImportedDicomFrames?.closeOwner()
                        latestImportedDicomFrames = null
                        latestImportedMedia = null
                        latestRecordedVideo = null
                        researchReportDraft = null
                        // Optical monitor capture has no validated pixel-to-millimetre calibration.
                        latestCapturedFrame = frame.copy(quantitativeMeasurementAllowed = false)
                    },
                    onVideoRecorded = { videoFile ->
                        analysisGeneration += 1
                        latestImportedDicomFrames?.closeOwner()
                        latestImportedDicomFrames = null
                        latestImportedMedia = null
                        latestCapturedFrame = null
                        researchReportDraft = null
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
                    analysisGeneration += 1
                    latestImportedDicomFrames?.closeOwner()
                    latestImportedDicomFrames = null
                    researchReportDraft = null
                    latestImportedMedia = asset
                    latestRecordedVideo = null
                    latestCapturedFrame = null
                }

                latestRecordedVideo?.let { video ->
                    ElevatedCard {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("تحلیل خودکار ویدئوی ضبط‌شده", style = MaterialTheme.typography.titleMedium)
                            Text("فایل رمزگذاری‌شده محلی: ${video.name}")
                            Text(videoSequenceStatus, style = MaterialTheme.typography.bodySmall)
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
                                    if (latestImportedMedia?.uri == asset.uri) {
                                        latestImportedDicomFrames?.closeOwner()
                                        latestImportedDicomFrames = DicomFrameBatch(dicomFrames)
                                        frameAnalysisStatus = if (sequenceCoordinator == null) {
                                            "فریم‌های DICOM آماده شدند و تا بارگذاری مدل پژوهشی به‌صورت محلی نگه‌داری می‌شوند."
                                        } else {
                                            "فریم‌های DICOM برای تحلیل خودکار به موتور محلی تحویل شدند."
                                        }
                                    } else {
                                        dicomFrames.forEach { frame ->
                                            if (!frame.bitmap.isRecycled) frame.bitmap.recycle()
                                        }
                                    }
                                }
                            }
                        }
                        else -> key(asset.uri) {
                            LocalImageReviewPanel(uri = asset.uri) { selectedFrame ->
                                if (latestImportedMedia?.uri == asset.uri) {
                                    latestCapturedFrame = selectedFrame.copy(quantitativeMeasurementAllowed = false)
                                } else if (!selectedFrame.bitmap.isRecycled) {
                                    selectedFrame.bitmap.recycle()
                                }
                            }
                        }
                    }
                }

                researchReportDraft?.let { draft ->
                    ElevatedCard {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("پیش‌نویس خودکار گزارش فنی پژوهشی", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "این گزارش فقط وضعیت پردازش و کنترل کیفیت فنی را ثبت می‌کند؛ فاقد تشخیص عروق، تعیین درصد تنگی، امتیاز SYNTAX و پیشنهاد درمان است.",
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodySmall
                            )
                            Text(draft.toPlainText(), style = MaterialTheme.typography.bodySmall)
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
                    Text(
                        if (isFrameAnalyzing) "تحلیل خودکار در حال اجراست..." else frameAnalysisStatus,
                        style = MaterialTheme.typography.bodySmall
                    )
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
