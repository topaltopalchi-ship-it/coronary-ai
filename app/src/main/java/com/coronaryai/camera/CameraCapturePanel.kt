package com.coronaryai.camera

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Matrix
import android.view.MotionEvent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.io.File
import com.coronaryai.media.EncryptedMediaStore
import com.coronaryai.imaging.FrameProvenance
import com.coronaryai.imaging.FrameQualityAssessor
import com.coronaryai.imaging.FrameQualityIssue
import com.coronaryai.imaging.FrameQualityResult
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

data class CapturedFrame(
    val id: String,
    val width: Int,
    val height: Int,
    val rotationDegrees: Int,
    /** Monotonic camera timestamp; null for sources that do not provide this clock. */
    val timestampNanos: Long?,
    val bitmap: Bitmap,
    val quantitativeMeasurementAllowed: Boolean = false,
    /** Source-relative DICOM Cine frame index; null for camera or ordinary still images. */
    val sourceFrameIndex: Long? = null,
    /** Source-relative DICOM acquisition time; null when the source has no valid timing metadata. */
    val sourceTimestampMillis: Long? = null,
    /** DICOM C-arm primary angle from the source header; never inferred from pixels. */
    val sourcePrimaryAngleDegrees: Double? = null,
    /** DICOM C-arm secondary angle from the source header; never inferred from pixels. */
    val sourceSecondaryAngleDegrees: Double? = null,
    /** Stable identifier derived only from source DICOM view-angle metadata when available. */
    val sourceViewIdentifier: String? = null,
    /** Stable source category used to prevent DICOM metadata being mistaken for camera metadata. */
    val sourceKind: String = "LOCAL_IMAGE",
    /** Source image dimensions reported by ImageDecoder before its target-size resize. */
    val originalSourceWidth: Int? = null,
    val originalSourceHeight: Int? = null
) {
    /** Preserves unknown source timing; DICOM time is never replaced with a synthetic zero. */
    val analysisTimestampMillis: Long?
        get() = resolveAnalysisTimestampMillis(sourceKind, sourceTimestampMillis, timestampNanos)
}

/** Resolves source time without inventing timestamps for DICOM or other untimed media. */
internal fun resolveAnalysisTimestampMillis(
    sourceKind: String,
    sourceTimestampMillis: Long?,
    timestampNanos: Long?
): Long? = sourceTimestampMillis ?: if (sourceKind == "DICOM") null else timestampNanos?.div(1_000_000L)

@Composable
fun CameraCapturePanel(
    onFrameCaptured: (CapturedFrame) -> Unit,
    onVideoRecorded: (File) -> Unit = {},
    onLiveQualityResult: (FrameQualityResult) -> Unit = {}
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val mainExecutor = remember(context) { ContextCompat.getMainExecutor(context) }
    val captureExecutor = remember(context) { Executors.newSingleThreadExecutor() }
    val analysisExecutor = remember(context) { Executors.newSingleThreadExecutor() }
    val qualityCallback by rememberUpdatedState(onLiveQualityResult)
    var liveQualityStatus by remember { mutableStateOf("کنترل کیفیت زنده در حال آماده‌سازی است.") }
    val mediaEncryptionExecutor = remember(context) { Executors.newSingleThreadExecutor() }
    val callbacksActive = remember { AtomicBoolean(true) }
    var activeRecording by remember { mutableStateOf<Recording?>(null) }
    val latestRecording by rememberUpdatedState(activeRecording)
    var isRecording by remember { mutableStateOf(false) }
    var recordingStatus by remember { mutableStateOf("ویدئو در صورت نیاز بدون صدا و به‌صورت موقت ضبط می‌شود.") }

    DisposableEffect(captureExecutor, analysisExecutor) {
        callbacksActive.set(true)
        onDispose {
            callbacksActive.set(false)
            latestRecording?.stop()
            analysisExecutor.shutdown()
            captureExecutor.shutdown()
            mediaEncryptionExecutor.shutdown()
        }
    }

    var hasPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var imageCapture by remember { mutableStateOf<ImageCapture?>(null) }
    var videoCapture by remember { mutableStateOf<VideoCapture<Recorder>?>(null) }
    var boundCamera by remember { mutableStateOf<Camera?>(null) }
    var focusStatus by remember { mutableStateOf("برای فوکوس، روی نقطه موردنظر در تصویر زنده لمس کنید.") }
    var cameraError by remember { mutableStateOf<String?>(null) }
    var isBound by remember { mutableStateOf(false) }
    val previewView = remember(context) {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FIT_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasPermission = granted
        cameraError = if (granted) null else "مجوز دوربین داده نشد."
    }

    DisposableEffect(lifecycleOwner, hasPermission, previewView) {
        var active = true
        var boundProvider: ProcessCameraProvider? = null
        var boundPreview: Preview? = null
        var boundCapture: ImageCapture? = null
        var boundVideo: VideoCapture<Recorder>? = null
        var boundAnalysis: ImageAnalysis? = null
        var previousAnalysisSample: Bitmap? = null
        if (hasPermission) {
            val providerFuture = ProcessCameraProvider.getInstance(context)
            providerFuture.addListener({
                if (active) {
                    try {
                        val provider = providerFuture.get()
                        val preview = Preview.Builder().build().also {
                            it.setSurfaceProvider(previewView.surfaceProvider)
                        }
                        val capture = ImageCapture.Builder()
                            // Preserve image detail for later review; capture latency is secondary.
                            .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                            .build()
                        val recorder = Recorder.Builder()
                            .setQualitySelector(
                                QualitySelector.from(
                                    Quality.HD,
                                    FallbackStrategy.lowerQualityOrHigherThan(Quality.SD)
                                )
                            )
                            .build()
                        val video = VideoCapture.withOutput(recorder)
                        val assessor = FrameQualityAssessor()
                        val frameCounter = AtomicLong(0L)
                        val sessionId = "camera-${System.currentTimeMillis()}"
                        var lastUiUpdateNanos = 0L
                        val analysis = ImageAnalysis.Builder()
                            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                            .setImageQueueDepth(1)
                            .build()
                        analysis.setAnalyzer(analysisExecutor) { image ->
                            var sample: Bitmap? = null
                            try {
                                sample = image.toLuminanceSampleBitmap()
                                val provenance = FrameProvenance(
                                    sourceId = sessionId,
                                    frameIndex = frameCounter.incrementAndGet(),
                                    timestampMillis = image.imageInfo.timestamp / 1_000_000L,
                                    sourceKind = "CAMERA_MONITOR",
                                    originalWidth = image.width,
                                    originalHeight = image.height,
                                    rotationDegrees = image.imageInfo.rotationDegrees
                                )
                                val result = assessor.assess(sample, provenance, previousAnalysisSample)
                                previousAnalysisSample?.takeIf { it !== sample }?.let { if (!it.isRecycled) it.recycle() }
                                previousAnalysisSample = sample
                                sample = null
                                val now = System.nanoTime()
                                if (now - lastUiUpdateNanos >= 500_000_000L) {
                                    lastUiUpdateNanos = now
                                    mainExecutor.execute {
                                        if (callbacksActive.get()) {
                                            liveQualityStatus = qualitySummary(result)
                                            qualityCallback(result)
                                        }
                                    }
                                }
                            } catch (_: Exception) {
                                sample?.let { if (!it.isRecycled) it.recycle() }
                            } finally {
                                image.close()
                            }
                        }
                        // Bind all use cases together so CameraX negotiates one camera session.
                        // Fall back to the established capture path if this device cannot support analysis.
                        val camera = try {
                            provider.bindToLifecycle(
                                lifecycleOwner,
                                CameraSelector.DEFAULT_BACK_CAMERA,
                                preview,
                                capture,
                                video,
                                analysis
                            ).also { boundAnalysis = analysis }
                        } catch (_: Exception) {
                            analysis.clearAnalyzer()
                            provider.unbind(preview, capture, video, analysis)
                            liveQualityStatus = "این گوشی تحلیل زنده هم‌زمان با ضبط را پشتیبانی نکرد؛ عکس و ویدئو فعال‌اند."
                            provider.bindToLifecycle(
                                lifecycleOwner,
                                CameraSelector.DEFAULT_BACK_CAMERA,
                                preview,
                                capture,
                                video
                            )
                        }
                        boundProvider = provider
                        boundPreview = preview
                        boundCapture = capture
                        boundVideo = video
                        imageCapture = capture
                        videoCapture = video
                        boundCamera = camera
                        focusStatus = "برای فوکوس، روی نقطه موردنظر در تصویر زنده لمس کنید."
                        cameraError = null
                        isBound = true
                    } catch (error: Exception) {
                        cameraError = "راه‌اندازی دوربین ناموفق بود: ${error.localizedMessage ?: "خطای ناشناخته"}"
                        isBound = false
                    }
                }
            }, mainExecutor)
        }
        onDispose {
            active = false
            val provider = boundProvider
            boundAnalysis?.clearAnalyzer()
            // The final 96x96 sample is small and becomes collectible with this effect.
            previousAnalysisSample = null
            val useCases = listOfNotNull(boundPreview, boundCapture, boundVideo, boundAnalysis)
            if (provider != null && useCases.isNotEmpty()) {
                provider.unbind(*useCases.toTypedArray())
            }
            imageCapture = null
            videoCapture = null
            boundCamera = null
            isBound = false
        }
    }

    ElevatedCard {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("دریافت تصویر زنده", style = MaterialTheme.typography.titleLarge)
            if (hasPermission) {
                AndroidView(
                    factory = { previewView },
                    modifier = Modifier.fillMaxWidth().height(240.dp),
                    update = { view ->
                        view.setOnTouchListener { _, event ->
                            if (event.action == MotionEvent.ACTION_UP) {
                                val camera = boundCamera
                                if (camera != null) {
                                    try {
                                        val point = view.meteringPointFactory.createPoint(event.x, event.y)
                                        val action = FocusMeteringAction.Builder(point)
                                            .setAutoCancelDuration(3, TimeUnit.SECONDS)
                                            .build()
                                        val focusFuture = camera.cameraControl.startFocusAndMetering(action)
                                        focusFuture.addListener({
                                            if (callbacksActive.get()) {
                                                try {
                                                    val result = focusFuture.get()
                                                    focusStatus = if (result.isFocusSuccessful) {
                                                        "فوکوس روی نقطه انتخابی موفق بود."
                                                    } else {
                                                        "فوکوس تأیید نشد؛ زاویه یا وضوح تصویر را تغییر دهید."
                                                    }
                                                } catch (_: Exception) {
                                                    if (callbacksActive.get()) {
                                                        focusStatus = "نتیجه فوکوس قابل دریافت نبود؛ وضوح تصویر را بررسی کنید."
                                                    }
                                                }
                                            }
                                        }, mainExecutor)
                                    } catch (error: Exception) {
                                        focusStatus = "فوکوس لمسی در این نقطه انجام نشد: ${error.localizedMessage ?: "خطای دوربین"}"
                                    }
                                }
                            }
                            true
                        }
                    }
                )
                Text(focusStatus, style = MaterialTheme.typography.bodySmall)
                Text(liveQualityStatus, style = MaterialTheme.typography.bodySmall)
                Button(
                    enabled = isBound && imageCapture != null,
                    onClick = {
                        val capture = imageCapture ?: return@Button
                        capture.takePicture(captureExecutor, object : ImageCapture.OnImageCapturedCallback() {
                            override fun onCaptureSuccess(image: ImageProxy) {
                                var bitmap: Bitmap? = null
                                var capturedFrame: CapturedFrame? = null
                                var failureMessage: String? = null
                                try {
                                    val rawBitmap = image.toBitmap()
                                    bitmap = rawBitmap
                                    val rotation = image.imageInfo.rotationDegrees
                                    val finalBitmap = if (rotation % 360 != 0) {
                                        Bitmap.createBitmap(
                                            rawBitmap, 0, 0, rawBitmap.width, rawBitmap.height,
                                            Matrix().apply { postRotate(rotation.toFloat()) }, true
                                        ).also { rotated ->
                                            if (rotated !== rawBitmap && !rawBitmap.isRecycled) rawBitmap.recycle()
                                        }
                                    } else rawBitmap
                                    bitmap = finalBitmap
                                    val timestamp = image.imageInfo.timestamp
                                    capturedFrame = CapturedFrame(
                                        id = "frame-$timestamp",
                                        width = finalBitmap.width,
                                        height = finalBitmap.height,
                                        rotationDegrees = 0,
                                        timestampNanos = timestamp,
                                        bitmap = finalBitmap
                                    )
                                } catch (error: Exception) {
                                    bitmap?.let { if (!it.isRecycled) it.recycle() }
                                    bitmap = null
                                    failureMessage = "خواندن پیکسل‌های تصویر ناموفق بود: ${error.localizedMessage ?: "خطای ناشناخته"}"
                                } finally {
                                    image.close()
                                }

                                try {
                                    mainExecutor.execute {
                                        val frame = capturedFrame
                                        if (frame != null && callbacksActive.get()) {
                                            try {
                                                onFrameCaptured(frame)
                                                cameraError = null
                                            } catch (error: Exception) {
                                                if (!frame.bitmap.isRecycled) frame.bitmap.recycle()
                                                cameraError = "تحویل فریم ناموفق بود: ${error.localizedMessage ?: "خطای ناشناخته"}"
                                            }
                                        } else {
                                            frame?.bitmap?.let { if (!it.isRecycled) it.recycle() }
                                            if (callbacksActive.get() && failureMessage != null) {
                                                cameraError = failureMessage
                                            }
                                        }
                                    }
                                } catch (_: java.util.concurrent.RejectedExecutionException) {
                                    bitmap?.let { if (!it.isRecycled) it.recycle() }
                                }
                            }

                            override fun onError(exception: ImageCaptureException) {
                                try {
                                    mainExecutor.execute {
                                        if (callbacksActive.get()) {
                                            cameraError = "گرفتن فریم ناموفق بود: ${exception.message ?: "خطای دوربین"}"
                                        }
                                    }
                                } catch (_: java.util.concurrent.RejectedExecutionException) {
                                    // The owning screen is already gone; there is no UI left to update.
                                }
                            }
                        })
                    }
                ) { Text("ثبت یک فریم از دوربین") }

                Button(
                    enabled = isBound && videoCapture != null && !isRecording,
                    onClick = {
                        val video = videoCapture ?: return@Button
                        val outputFile = File(context.cacheDir, "angiography-${System.currentTimeMillis()}.mp4")
                        try {
                            val outputOptions = FileOutputOptions.Builder(outputFile)
                                .setFileSizeLimit(200L * 1024L * 1024L)
                                .build()
                            activeRecording = video.output
                                .prepareRecording(context, outputOptions)
                                .start(mainExecutor) { event ->
                                    when (event) {
                                        is VideoRecordEvent.Start -> {
                                            if (callbacksActive.get()) {
                                                isRecording = true
                                                recordingStatus = "ضبط ویدئوی بی‌صدا در حال انجام است."
                                            }
                                        }
                                        is VideoRecordEvent.Status -> {
                                            if (callbacksActive.get()) {
                                                recordingStatus = "ضبط ویدئو ادامه دارد؛ حجم موقت: ${event.recordingStats.numBytesRecorded / 1024} KB"
                                            }
                                        }
                                        is VideoRecordEvent.Finalize -> {
                                            if (callbacksActive.get()) {
                                                isRecording = false
                                                activeRecording = null
                                                val sizeLimitReached =
                                                    event.error == VideoRecordEvent.Finalize.ERROR_FILE_SIZE_LIMIT_REACHED
                                                val usableOutput = (!event.hasError() || sizeLimitReached) &&
                                                    outputFile.exists() && outputFile.length() > 0L
                                                if (usableOutput) {
                                                    recordingStatus = "ضبط پایان یافت؛ در حال رمزگذاری فایل ویدئو..."
                                                    try {
                                                        mediaEncryptionExecutor.execute {
                                                            val encryptedFile = File(
                                                                context.cacheDir,
                                                                "${outputFile.nameWithoutExtension}.cae"
                                                            )
                                                            try {
                                                                EncryptedMediaStore.encrypt(outputFile, encryptedFile)
                                                                if (!outputFile.delete()) {
                                                                    encryptedFile.delete()
                                                                    throw java.io.IOException("Could not remove the plaintext camera recording.")
                                                                }
                                                                try {
                                                                    mainExecutor.execute {
                                                                        if (callbacksActive.get()) {
                                                                            recordingStatus = if (sizeLimitReached) {
                                                                            "ویدئوی سقف‌دار رمزگذاری شد و آماده مرور است."
                                                                        } else {
                                                                            "ویدئوی رمزگذاری‌شده آماده مرور است: ${encryptedFile.length() / 1024} KB"
                                                                        }
                                                                            try {
                                                                                onVideoRecorded(encryptedFile)
                                                                            } catch (error: Exception) {
                                                                                encryptedFile.delete()
                                                                                cameraError = "تحویل ویدئوی رمزگذاری‌شده ناموفق بود: ${error.localizedMessage ?: "خطای ناشناخته"}"
                                                                            }
                                                                        } else {
                                                                            encryptedFile.delete()
                                                                        }
                                                                    }
                                                                } catch (error: java.util.concurrent.RejectedExecutionException) {
                                                                    encryptedFile.delete()
                                                                }
                                                            } catch (error: Exception) {
                                                                outputFile.delete()
                                                                encryptedFile.delete()
                                                                mainExecutor.execute {
                                                                    if (callbacksActive.get()) {
                                                                        recordingStatus = "رمزگذاری ویدئو ناموفق بود."
                                                                        cameraError = "فایل موقت حذف شد؛ رمزگذاری انجام نشد: ${error.localizedMessage ?: "خطای ناشناخته"}"
                                                                    }
                                                                }
                                                            }
                                                        }
                                                    } catch (error: java.util.concurrent.RejectedExecutionException) {
                                                        outputFile.delete()
                                                        cameraError = "صف رمزگذاری بسته است؛ فایل خام حذف شد."
                                                    }
                                                } else {
                                                    outputFile.delete()
                                                    recordingStatus = "ضبط ویدئو کامل نشد."
                                                    cameraError = "ذخیره موقت ویدئو ناموفق بود (کد ${event.error})."
                                                }
                                            } else {
                                                outputFile.delete()
                                            }
                                        }
                                    }
                                }
                        } catch (error: Exception) {
                            outputFile.delete()
                            isRecording = false
                            activeRecording = null
                            cameraError = "شروع ضبط ویدئو ناموفق بود: ${error.localizedMessage ?: "خطای ناشناخته"}"
                        }
                    }
                ) { Text("شروع ضبط ویدئو") }
                Button(
                    enabled = isRecording && activeRecording != null,
                    onClick = {
                        recordingStatus = "در حال نهایی‌سازی ویدئو..."
                        activeRecording?.stop()
                    }
                ) { Text("پایان ضبط ویدئو") }
                Text(recordingStatus, style = MaterialTheme.typography.bodySmall)
                Text(
                    "فریم عکس در حافظه موقت قرار می‌گیرد. ویدئو بدون صدا ضبط و پس از پایان ضبط با رمزگذاری قطعه‌ای AES-GCM ذخیره می‌شود؛ فایل خام پس از رمزگذاری حذف می‌شود.",
                    style = MaterialTheme.typography.bodySmall
                )
            } else {
                Text("برای نمایش تصویر زنده، مجوز دوربین لازم است.")
                Button(onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) }) {
                    Text("دادن مجوز دوربین")
                }
            }
            cameraError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }
}


/** Builds a small grayscale sample directly from the Y plane; never retains the camera buffer. */
private fun ImageProxy.toLuminanceSampleBitmap(maxSide: Int = 96): Bitmap {
    require(format == android.graphics.ImageFormat.YUV_420_888) { "Unsupported camera image format" }
    val plane = planes.firstOrNull() ?: error("Camera luminance plane is missing")
    val buffer = plane.buffer
    val base = buffer.position()
    val outWidth = minOf(maxSide, width).coerceAtLeast(1)
    val outHeight = minOf(maxSide, height).coerceAtLeast(1)
    val pixels = IntArray(outWidth * outHeight)
    for (outY in 0 until outHeight) {
        val sourceY = (outY.toLong() * height / outHeight).toInt().coerceAtMost(height - 1)
        for (outX in 0 until outWidth) {
            val sourceX = (outX.toLong() * width / outWidth).toInt().coerceAtMost(width - 1)
            val index = base + sourceY * plane.rowStride + sourceX * plane.pixelStride
            val luminance = buffer.get(index).toInt() and 0xff
            pixels[outY * outWidth + outX] =
                android.graphics.Color.rgb(luminance, luminance, luminance)
        }
    }
    return Bitmap.createBitmap(pixels, outWidth, outHeight, Bitmap.Config.ARGB_8888)
}

private fun qualitySummary(result: FrameQualityResult): String {
    val labels = result.issues.mapNotNull {
        when (it) {
            FrameQualityIssue.INVALID_FRAME -> "فریم نامعتبر"
            FrameQualityIssue.TOO_DARK -> "نور کم"
            FrameQualityIssue.TOO_BRIGHT -> "نور زیاد"
            FrameQualityIssue.LOW_CONTRAST -> "کنتراست پایین"
            FrameQualityIssue.POSSIBLE_BLUR -> "احتمال تاری"
            FrameQualityIssue.HIGH_INTERFRAME_MOTION -> "حرکت زیاد تصویر"
        }
    }
    val details = if (labels.isEmpty()) "هشدار فنی شناسایی نشد" else labels.joinToString("، ")
    return "کیفیت تصویری آزمایشی: ${result.qualityScore}/100؛ ${details}. این امتیاز تشخیصی نیست."
}
