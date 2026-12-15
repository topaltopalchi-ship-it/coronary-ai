package com.coronaryai

import android.os.Bundle
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.input.PasswordVisualTransformation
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
import com.coronaryai.imaging.SourceImageCoordinateTransform
import com.coronaryai.imaging.SpatialSegmentationMask
import com.coronaryai.imaging.CoronarySegmentationRole
import com.coronaryai.imaging.ResearchSegmentationOverlayPanel
import com.coronaryai.imaging.BinarySkeletonGraph
import com.coronaryai.imaging.SkeletonizationResult
import com.coronaryai.imaging.SequenceFrameInput
import com.coronaryai.media.LocalMediaAsset
import com.coronaryai.media.LocalImageReviewPanel
import com.coronaryai.media.DicomMetadataReviewPanel
import com.coronaryai.media.DicomNativeFramePreviewPanel
import com.coronaryai.media.MediaImportPanel
import com.coronaryai.media.EncryptedVideoSequenceAnalyzer
import com.coronaryai.learning.ApprovedTrainingDatasetExporter
import com.coronaryai.online.ZeroGpuTeacherClient
import com.coronaryai.domain.CaseReportDraft
import com.coronaryai.domain.ResearchReportDraftFactory
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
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
        var remoteOptIn by remember { mutableStateOf(false) }
        var remoteResearchAuthorized by remember { mutableStateOf(false) }
        var remoteDeidReviewed by remember { mutableStateOf(false) }
        var remoteAccessToken by remember { mutableStateOf("") }
        var isRemoteSubmitting by remember { mutableStateOf(false) }
        var remoteTeacherStatus by remember { mutableStateOf("ارسال آنلاین خاموش است؛ هیچ تصویری ارسال نمی‌شود.") }
        var isFrameAnalyzing by remember { mutableStateOf(false) }
        var latestSegmentationMask by remember { mutableStateOf<SpatialSegmentationMask?>(null) }
        var latestSkeletonGraph by remember { mutableStateOf<BinarySkeletonGraph?>(null) }
        var latestSkeletonStatus by remember { mutableStateOf("خط مرکزی هنوز استخراج نشده است.") }
        var segmentationBackgroundClassIndex by remember { mutableStateOf<Int?>(null) }
        var isVideoSequenceAnalyzing by remember { mutableStateOf(false) }
        var videoSequenceStatus by remember { mutableStateOf("پس از بارگذاری مدل پژوهشی، تحلیل چندفریمی ویدئوی رمزگذاری‌شده فعال می‌شود.") }
        var researchReportDraft by remember { mutableStateOf<CaseReportDraft?>(null) }
        var analysisGeneration by remember { mutableIntStateOf(0) }
        var activeDashboardSection by remember { mutableStateOf("home") }
        var showTrainingExportConfirmation by remember { mutableStateOf(false) }
        var showTrainingTransferConfirmation by remember { mutableStateOf(false) }
        var showTrainingDeleteConfirmation by remember { mutableStateOf(false) }
        var isTrainingDeleting by remember { mutableStateOf(false) }
        var isTrainingExporting by remember { mutableStateOf(false) }
        var isTrainingTransferring by remember { mutableStateOf(false) }
        var trainingExportDirectory by remember { mutableStateOf<File?>(null) }
        var trainingExportStatus by remember { mutableStateOf("بسته آموزشی فقط پس از تأیید نمونه‌ها و وجود حداقل سه گروه بیمار قابل تهیه است.") }
        val scope = rememberCoroutineScope()
        val trainingZipLauncher = rememberLauncherForActivityResult(
            contract = ActivityResultContracts.CreateDocument("application/zip")
        ) { uri ->
            val source = trainingExportDirectory
            if (uri != null && source != null) {
                isTrainingTransferring = true
                trainingExportStatus = "در حال انتقال بسته رمزگشایی‌شده به محل انتخابی شما..."
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) {
                            val output = context.contentResolver.openOutputStream(uri, "w")
                                ?: throw IllegalStateException("امکان ایجاد فایل در مقصد انتخابی وجود ندارد.")
                            output.use { stream ->
                                ZipOutputStream(stream).use { zip ->
                                    source.walkTopDown().filter { it.isFile }.forEach { file ->
                                        val relative = file.relativeTo(source).invariantSeparatorsPath
                                        zip.putNextEntry(ZipEntry(relative))
                                        file.inputStream().buffered().use { input -> input.copyTo(zip) }
                                        zip.closeEntry()
                                    }
                                }
                            }
                        }
                        trainingExportStatus = "فایل ZIP در مقصد انتخابی ذخیره شد. داده‌ها بدون رمزگذاری‌اند؛ مقصد را امن نگه دارید و پس از انتقال کنترل‌شده، نسخه موقت را حذف کنید."
                    } catch (failure: Exception) {
                        trainingExportStatus = "انتقال انجام نشد: ${failure.message ?: "خطای نامشخص"}"
                    } finally {
                        isTrainingTransferring = false
                    }
                }
            } else if (uri == null) {
                trainingExportStatus = "انتقال لغو شد؛ بسته در فضای خصوصی برنامه باقی مانده است."
            }
        }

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
            latestSegmentationMask = null
            latestSkeletonGraph = null
            latestSkeletonStatus = "در انتظار خروجی قطعه‌بندی..."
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
                                    timestampMillis = frame.analysisTimestampMillis,
                                    sourceKind = frame.sourceKind,
                                    viewIdentifier = frame.sourceViewIdentifier ?: "unspecified",
                                    acquisitionAngleDegrees = frame.sourcePrimaryAngleDegrees,
                                    acquisitionSecondaryAngleDegrees = frame.sourceSecondaryAngleDegrees,
                                    originalWidth = frame.width,
                                    originalHeight = frame.height,
                                    rotationDegrees = frame.rotationDegrees,
                                    sourceImageTransform = if (
                                        frame.originalSourceWidth != null &&
                                        frame.originalSourceHeight != null
                                    ) {
                                        SourceImageCoordinateTransform(
                                            sourceImageWidth = frame.originalSourceWidth,
                                            sourceImageHeight = frame.originalSourceHeight,
                                            decodedFrameWidth = frame.width,
                                            decodedFrameHeight = frame.height
                                        )
                                    } else null
                                )
                            )
                        ),
                        cancellationCheck = { analysisContext.ensureActive() }
                    )
                }
                currentCoroutineContext().ensureActive()
                val analyzedFrame = result.analyzedFrames.firstOrNull()?.analysis
                val inference = analyzedFrame?.inference
                if (generation == analysisGeneration) {
                    latestSegmentationMask = analyzedFrame?.sourceFrameMask
                    val skeletonResult = analyzedFrame?.skeletonization
                    latestSkeletonGraph = (skeletonResult as? SkeletonizationResult.Extracted)?.graph
                    latestSkeletonStatus = when (skeletonResult) {
                        is SkeletonizationResult.Extracted -> {
                            val pixelPath = skeletonResult.graph.simplePathMeasurementOrNull()
                            if (pixelPath == null) {
                                "گراف خط مرکزی پژوهشی استخراج شد؛ تعداد پیکسل‌ها: ${skeletonResult.graph.skeletonPixels.size}. به علت شاخه‌دار یا چرخه‌ای بودن، طول یک مسیر واحد محاسبه نشد."
                            } else {
                                "خط مرکزی پژوهشی استخراج شد؛ طول مسیر: ${"%.1f".format(pixelPath.pixelLength)} پیکسل. این مقدار طول ضایعه یا اندازه میلی‌متری نیست."
                            }
                        }
                        is SkeletonizationResult.Rejected ->
                            "خط مرکزی استخراج نشد: ${skeletonResult.reason}"
                        null -> "خط مرکزی در دسترس نیست؛ کلاس لومن یا خروجی معتبر مدل وجود ندارد."
                    }
                }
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
                                    timestampMillis = frame.analysisTimestampMillis,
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

        Scaffold(containerColor = androidx.compose.ui.graphics.Color(0xFF101827)) { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Surface(
                    color = androidx.compose.ui.graphics.Color(0xFF17263A),
                    shape = MaterialTheme.shapes.extraLarge,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(18.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("CORONARY AI", style = MaterialTheme.typography.headlineSmall, color = androidx.compose.ui.graphics.Color.White)
                            Text("سامانه تحلیل تصاویر عروق کرونر", style = MaterialTheme.typography.bodySmall, color = androidx.compose.ui.graphics.Color(0xFFB7C9DA))
                        }
                        Text("♥", style = MaterialTheme.typography.headlineLarge, color = androidx.compose.ui.graphics.Color(0xFF55D8C5))
                    }
                }
                Surface(
                    color = androidx.compose.ui.graphics.Color(0xFF1D3445),
                    shape = MaterialTheme.shapes.large,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text("◉", style = MaterialTheme.typography.headlineMedium, color = androidx.compose.ui.graphics.Color(0xFF58D9C6))
                        Column(Modifier.weight(1f)) {
                            Text("موتور هوشمند آفلاین", color = androidx.compose.ui.graphics.Color.White, style = MaterialTheme.typography.titleSmall)
                            Text(
                                if (sequenceCoordinator == null) "مدل محلی هنوز بارگذاری نشده" else "موتور محلی بارگذاری شده",
                                color = androidx.compose.ui.graphics.Color(0xFFB7C9DA),
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        Surface(color = androidx.compose.ui.graphics.Color(0xFF34465A), shape = MaterialTheme.shapes.small) {
                            Text(if (sequenceCoordinator == null) "در انتظار مدل" else "آماده", modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp), color = androidx.compose.ui.graphics.Color.White, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
                if (activeDashboardSection == "home") {
                Text("ورود تصاویر", color = androidx.compose.ui.graphics.Color.White, style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ElevatedCard(
                        onClick = { activeDashboardSection = "camera" },
                        modifier = Modifier.weight(1f).height(112.dp),
                        colors = CardDefaults.elevatedCardColors(containerColor = androidx.compose.ui.graphics.Color(0xFF173D59))
                    ) {
                        Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.SpaceBetween) {
                            Text("📷", style = MaterialTheme.typography.headlineMedium)
                            Text("دوربین زنده", color = androidx.compose.ui.graphics.Color.White, style = MaterialTheme.typography.titleSmall)
                            Text("تصویربرداری از مانیتور", color = androidx.compose.ui.graphics.Color(0xFFC4D8E9), style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    ElevatedCard(
                        onClick = { activeDashboardSection = "import" },
                        modifier = Modifier.weight(1f).height(112.dp),
                        colors = CardDefaults.elevatedCardColors(containerColor = androidx.compose.ui.graphics.Color(0xFF24405B))
                    ) {
                        Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.SpaceBetween) {
                            Text("📁", style = MaterialTheme.typography.headlineMedium)
                            Text("ورود از USB", color = androidx.compose.ui.graphics.Color.White, style = MaterialTheme.typography.titleSmall)
                            Text("انتخاب فایل و ویدئو", color = androidx.compose.ui.graphics.Color(0xFFC4D8E9), style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ElevatedCard(
                        onClick = { activeDashboardSection = "import" },
                        modifier = Modifier.weight(1f).height(112.dp),
                        colors = CardDefaults.elevatedCardColors(containerColor = androidx.compose.ui.graphics.Color(0xFF28405A))
                    ) {
                        Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.SpaceBetween) {
                            Text("🩻", style = MaterialTheme.typography.headlineMedium)
                            Text("ورود DICOM", color = androidx.compose.ui.graphics.Color.White, style = MaterialTheme.typography.titleSmall)
                            Text("انتخاب تصاویر آنژیو", color = androidx.compose.ui.graphics.Color(0xFFC4D8E9), style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ElevatedCard(
                        onClick = { activeDashboardSection = "single-image" },
                        modifier = Modifier.fillMaxWidth().height(104.dp),
                        colors = CardDefaults.elevatedCardColors(containerColor = androidx.compose.ui.graphics.Color(0xFF15546A))
                    ) {
                        Row(
                            Modifier.fillMaxSize().padding(12.dp),
                            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text("🖼️", style = MaterialTheme.typography.headlineMedium)
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("تحلیل تک‌تصویر آنژیوگرافی", color = androidx.compose.ui.graphics.Color.White, style = MaterialTheme.typography.titleSmall)
                                Text("ورود یک عکس ثابت و بازبینی کیفیت تصویر", color = androidx.compose.ui.graphics.Color(0xFFC4D8E9), style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ElevatedCard(
                        onClick = { activeDashboardSection = "training" },
                        modifier = Modifier.weight(1f).height(112.dp),
                        colors = CardDefaults.elevatedCardColors(containerColor = androidx.compose.ui.graphics.Color(0xFF174B62))
                    ) {
                        Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.SpaceBetween) {
                            Text("🧠", style = MaterialTheme.typography.headlineMedium)
                            Text("آموزش پژوهشی", color = androidx.compose.ui.graphics.Color.White, style = MaterialTheme.typography.titleSmall)
                            Text("مدیریت مجموعه داده", color = androidx.compose.ui.graphics.Color(0xFFC4D8E9), style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
                }
                if (activeDashboardSection != "home") {
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        TextButton(onClick = { activeDashboardSection = "home" }) { Text("← بازگشت به داشبورد") }
                        Spacer(Modifier.weight(1f))
                        Text(
                            when (activeDashboardSection) { "camera" -> "دوربین زنده"; "import" -> "ورود فایل"; "single-image" -> "تحلیل تک‌تصویر"; "model" -> "مدیریت مدل"; "training" -> "آموزش پژوهشی"; else -> "داشبورد" },
                            color = androidx.compose.ui.graphics.Color.White,
                            style = MaterialTheme.typography.titleSmall
                        )
                    }
                }
                if (activeDashboardSection == "training") {
                    ElevatedCard {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("بسته‌بندی داده‌های تأییدشده", style = MaterialTheme.typography.titleLarge)
                            Text(
                                "این عملیات تصاویر و ماسک‌های رمزگذاری‌شده را به PNG و CSV تبدیل می‌کند. خروجی بدون رمزگذاری است اما فقط در فضای خصوصی برنامه ذخیره می‌شود؛ هیچ فایلی به اینترنت یا فضای اشتراکی ارسال نمی‌شود.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                            Text(trainingExportStatus, style = MaterialTheme.typography.bodySmall)
                            trainingExportDirectory?.let {
                                OutlinedButton(
                                    onClick = { showTrainingTransferConfirmation = true },
                                    enabled = !isTrainingTransferring,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(if (isTrainingTransferring) "در حال انتقال..." else "ذخیره ZIP در محل انتخابی")
                                }
                            }
                            trainingExportDirectory?.let {
                                OutlinedButton(
                                    onClick = { showTrainingDeleteConfirmation = true },
                                    enabled = !isTrainingDeleting && !isTrainingTransferring,
                                    modifier = Modifier.fillMaxWidth()
                                ) { Text(if (isTrainingDeleting) "در حال حذف نسخه موقت..." else "حذف نسخه موقت رمزگشایی‌شده") }
                            }
                            Button(
                                onClick = { showTrainingExportConfirmation = true },
                                enabled = !isTrainingExporting,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(if (isTrainingExporting) "در حال تهیه بسته..." else "تهیه بسته آموزشی محلی")
                            }
                            if (showTrainingDeleteConfirmation) {
                                AlertDialog(
                                    onDismissRequest = { showTrainingDeleteConfirmation = false },
                                    title = { Text("حذف نسخه موقت") },
                                    text = { Text("فقط پوشه خروجی بدون رمزگذاری که همین برنامه ساخته حذف می‌شود. مجموعه اصلی رمزگذاری‌شده و فایل ZIP انتخابی شما دست‌نخورده می‌مانند. ادامه می‌دهید؟") },
                                    confirmButton = {
                                        TextButton(onClick = {
                                            showTrainingDeleteConfirmation = false
                                            val target = trainingExportDirectory
                                            isTrainingDeleting = true
                                            scope.launch {
                                                val deleted = withContext(Dispatchers.IO) {
                                                    val root = context.noBackupFilesDir.canonicalFile
                                                    val candidate = target?.canonicalFile
                                                    if (candidate == null || candidate.parentFile != root ||
                                                        !candidate.name.matches(Regex("coronary_training_export_[0-9]+")) ||
                                                        !candidate.exists() || !candidate.isDirectory) {
                                                        false
                                                    } else {
                                                        candidate.deleteRecursively()
                                                    }
                                                }
                                                if (deleted) {
                                                    trainingExportDirectory = null
                                                    trainingExportStatus = "نسخه موقت بدون رمزگذاری حذف شد؛ مجموعه اصلی رمزگذاری‌شده باقی است."
                                                } else {
                                                    trainingExportStatus = "حذف انجام نشد؛ مسیر خارج از محدوده مجاز یا پوشه قابل حذف نبود."
                                                }
                                                isTrainingDeleting = false
                                            }
                                        }) { Text("حذف نسخه موقت") }
                                    },
                                    dismissButton = {
                                        TextButton(onClick = { showTrainingDeleteConfirmation = false }) { Text("انصراف") }
                                    }
                                )
                            }
                            if (showTrainingTransferConfirmation) {
                                AlertDialog(
                                    onDismissRequest = { showTrainingTransferConfirmation = false },
                                    title = { Text("انتقال فایل‌های پزشکی") },
                                    text = { Text("یک فایل ZIP شامل تصاویر و ماسک‌های بدون رمزگذاری ساخته می‌شود و در محلی که خودتان انتخاب می‌کنید ذخیره خواهد شد. فقط مقصد امن و مجاز سازمانی را انتخاب کنید. ادامه می‌دهید؟") },
                                    confirmButton = {
                                        TextButton(onClick = {
                                            showTrainingTransferConfirmation = false
                                            trainingZipLauncher.launch("coronary_training_export.zip")
                                        }) { Text("انتخاب مقصد") }
                                    },
                                    dismissButton = {
                                        TextButton(onClick = { showTrainingTransferConfirmation = false }) { Text("انصراف") }
                                    }
                                )
                            }
                            if (showTrainingExportConfirmation) {
                                AlertDialog(
                                    onDismissRequest = { showTrainingExportConfirmation = false },
                                    title = { Text("تأیید خروجی پژوهشی") },
                                    text = { Text("خروجی شامل تصاویر پزشکی بدون رمزگذاری خواهد بود. آیا مجاز هستید این داده‌های تأییدشده را در فضای خصوصی همین برنامه آماده کنید؟") },
                                    confirmButton = {
                                        TextButton(onClick = {
                                            showTrainingExportConfirmation = false
                                            isTrainingExporting = true
                                            trainingExportStatus = "در حال بررسی مجوزها، سوابق ممیزی و ساخت فایل‌های PNG/CSV..."
                                            scope.launch {
                                                val destination = File(
                                                    context.noBackupFilesDir,
                                                    "coronary_training_export_${System.currentTimeMillis()}"
                                                )
                                                val result = withContext(Dispatchers.IO) {
                                                    ApprovedTrainingDatasetExporter(context).export(destination)
                                                }
                                                trainingExportDirectory = (result as? ApprovedTrainingDatasetExporter.Result.Exported)?.directory
                                                trainingExportStatus = when (result) {
                                                    is ApprovedTrainingDatasetExporter.Result.Exported ->
                                                        "بسته آماده شد: ${result.sampleCount} نمونه از ${result.patientCount} گروه بیمار. پیش از آموزش، همه ماسک‌ها باید دوباره بازبینی و تأیید شوند."
                                                    is ApprovedTrainingDatasetExporter.Result.Rejected ->
                                                        "خروجی مجاز نیست: ${result.reason}"
                                                    is ApprovedTrainingDatasetExporter.Result.Failed ->
                                                        "ساخت بسته ناموفق بود: ${result.reason}"
                                                }
                                                isTrainingExporting = false
                                            }
                                        }) { Text("تأیید و ادامه") }
                                    },
                                    dismissButton = {
                                        TextButton(onClick = { showTrainingExportConfirmation = false }) { Text("انصراف") }
                                    }
                                )
                            }
                        }
                    }
                }
                if (activeDashboardSection == "camera") {
                    CameraCapturePanel(
                        onFrameCaptured = { frame ->
                            analysisGeneration += 1
                            latestImportedDicomFrames?.closeOwner()
                            latestImportedDicomFrames = null
                            latestImportedMedia = null
                            latestRecordedVideo = null
                            researchReportDraft = null
                            latestSegmentationMask = null
                            latestSkeletonGraph = null
                            latestSkeletonStatus = "تصویر جدید؛ منتظر تحلیل هستیم."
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
                }
                if (activeDashboardSection == "import" || activeDashboardSection == "single-image") {
                    LocalModelPackageInstallPanel(onRuntimeLoaded = { runtime, descriptor, segmentationSpec ->
                        segmentationBackgroundClassIndex = segmentationSpec.classIndexFor(CoronarySegmentationRole.BACKGROUND)
                        if (sequenceCoordinator == null) {
                            sequenceCoordinator = OfflineSequenceAnalysisCoordinator(
                                frameCoordinator = OfflineFrameAnalysisCoordinator(
                                    pipeline = OfflineSegmentationPipeline(runtime),
                                    inputWidth = descriptor.inputWidth,
                                    inputHeight = descriptor.inputHeight,
                                    segmentationSpec = segmentationSpec
                                )
                            )
                            frameAnalysisStatus = "موتور محلی به مسیر مشترک تحلیل فریم متصل شد؛ خروجی صرفاً پژوهشی است."
                        }
                    })
                    if (activeDashboardSection == "single-image") {
                        ElevatedCard {
                            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("ورود مستقل یک تصویر ثابت", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    "این مسیر فقط فایل تصویری را می‌پذیرد؛ ویدئو و DICOM در این بخش انتخاب نمی‌شوند. پس از بارگذاری، تصویر برای بازبینی و کنترل کیفیت فنی نمایش داده می‌شود.",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                    }
                    MediaImportPanel(imagesOnly = activeDashboardSection == "single-image") { asset ->
                        analysisGeneration += 1
                        latestImportedDicomFrames?.closeOwner()
                        latestImportedDicomFrames = null
                        researchReportDraft = null
                        latestImportedMedia = asset
                        latestSegmentationMask = null
                        latestSkeletonGraph = null
                        latestSkeletonStatus = "رسانه جدید؛ منتظر تحلیل هستیم."
                        latestRecordedVideo = null
                        latestCapturedFrame = null
                    }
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
                    LaunchedEffect(frame.id) {
                        // Consent is per frame/case; never carry approval to a newly selected image.
                        remoteOptIn = false
                        remoteResearchAuthorized = false
                        remoteDeidReviewed = false
                        remoteAccessToken = ""
                        remoteTeacherStatus = "فریم جدید انتخاب شد؛ برای این فریم تأییدهای جداگانه لازم است."
                    }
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

                    ElevatedCard {
                        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("تحلیل پژوهشی آنلاین (ZeroGPU)", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "با فعال‌کردن گزینه‌ها و فشردن دکمه، فقط همین فریم PNG به سرور پژوهشی ارسال می‌شود. اطلاعات DICOM، نام فایل و یادداشت بیمار ارسال نمی‌شود. تا زمان راه‌اندازی سرور و مدل معتبر، نتیجه تشخیصی در دسترس نیست. کلید دسترسی را فقط پس از تنظیم Secret در Space وارد کنید؛ در APK ذخیره نمی‌شود.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                            OutlinedTextField(
                                value = remoteAccessToken,
                                onValueChange = { remoteAccessToken = it },
                                modifier = Modifier.fillMaxWidth(),
                                label = { Text("کلید دسترسی سرویس پژوهشی") },
                                singleLine = true,
                                visualTransformation = PasswordVisualTransformation()
                            )
                            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                Checkbox(checked = remoteOptIn, onCheckedChange = { remoteOptIn = it })
                                Text("درخواست آگاهانه من برای ارسال همین فریم به سرویس آنلاین")
                            }
                            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                Checkbox(checked = remoteResearchAuthorized, onCheckedChange = { remoteResearchAuthorized = it })
                                Text("مجوز پژوهشی/سازمانی لازم را دارم")
                            }
                            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                Checkbox(checked = remoteDeidReviewed, onCheckedChange = { remoteDeidReviewed = it })
                                Text("تأیید می‌کنم هیچ نام، شماره پرونده، تاریخ تولد یا شناسه‌ای داخل خود تصویر دیده نمی‌شود")
                            }
                            Button(
                                enabled = remoteOptIn && remoteResearchAuthorized && remoteDeidReviewed && remoteAccessToken.isNotBlank() && !isRemoteSubmitting,
                                onClick = {
                                    val safeCopy = frame.bitmap.copy(Bitmap.Config.ARGB_8888, false)
                                    if (safeCopy == null) {
                                        remoteTeacherStatus = "کپی امن تصویر ناموفق بود؛ چیزی ارسال نشد."
                                    } else {
                                        isRemoteSubmitting = true
                                        remoteTeacherStatus = "در حال تلاش برای اتصال امن؛ این سرویس فعلاً ممکن است پیکربندی نشده باشد."
                                        scope.launch {
                                            try {
                                                val result = ZeroGpuTeacherClient(accessToken = remoteAccessToken).submitFrame(
                                                    safeCopy,
                                                    ZeroGpuTeacherClient.Consent(
                                                        userOptIn = remoteOptIn,
                                                        researchAuthorizationConfirmed = remoteResearchAuthorized,
                                                        deIdentificationReviewed = remoteDeidReviewed
                                                    )
                                                )
                                                if (latestCapturedFrame?.id == frame.id) {
                                                    remoteTeacherStatus = when (result) {
                                                    is ZeroGpuTeacherClient.Result.Proposal -> {
                                                        val payload = result.payload
                                                        "پاسخ پژوهشی دریافت شد. مدل: ${payload.optString("model_id")}، نسخه: ${payload.optString("model_revision")}. این خروجی صرفاً برای بازبینی پژوهشی است و تشخیص یا توصیه درمانی نیست."
                                                    }
                                                    is ZeroGpuTeacherClient.Result.Rejected ->
                                                        "پاسخ معتبر دریافت نشد [${result.code}]: ${result.message}"
                                                    }
                                                }
                                            } catch (failure: Exception) {
                                                if (latestCapturedFrame?.id == frame.id) {
                                                    remoteTeacherStatus = "ارسال انجام نشد: ${failure.message ?: "خطای نامشخص"}؛ نتیجه‌ای ساخته یا حدس زده نشد."
                                                }
                                            } finally {
                                                if (!safeCopy.isRecycled) safeCopy.recycle()
                                                isRemoteSubmitting = false
                                            }
                                        }
                                    }
                                }
                            ) {
                                Text(if (isRemoteSubmitting) "در حال ارسال..." else "ارسال همین فریم برای تحلیل پژوهشی")
                            }
                            Text(remoteTeacherStatus, style = MaterialTheme.typography.bodySmall)
                        }
                    }

                    latestSegmentationMask?.let { mask ->
                        ResearchSegmentationOverlayPanel(
                            image = frame.bitmap,
                            mask = mask,
                            backgroundClassIndex = segmentationBackgroundClassIndex,
                            skeleton = latestSkeletonGraph,
                            skeletonStatus = latestSkeletonStatus
                        )
                    }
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
                Text("پردازش محلی به‌صورت پیش‌فرض است؛ ارسال هر فریم به سرویس ابری فقط با سه تأیید مستقل و کلید دسترسی انجام می‌شود.", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
