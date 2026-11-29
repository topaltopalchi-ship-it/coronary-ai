package com.coronaryai

import android.os.Bundle
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.coronaryai.camera.CameraCapturePanel
import com.coronaryai.camera.CapturedFrame
import com.coronaryai.media.LocalMediaAsset
import com.coronaryai.media.MediaImportPanel
import com.coronaryai.media.VideoFrameReviewPanel
import com.coronaryai.imaging.ImageQualityReviewPanel
import com.coronaryai.imaging.PerspectiveCorrectionPanel
import com.coronaryai.domain.CalibrationResult
import com.coronaryai.domain.CatheterCalibration
import com.coronaryai.domain.CatheterFrench
import com.coronaryai.domain.FrameCalibration
import com.coronaryai.domain.ImageQuality
import com.coronaryai.domain.MeasurementStatus
import com.coronaryai.domain.VesselMeasurement
import com.coronaryai.domain.VesselMeasurementCalculator
import java.io.File
import java.util.Locale

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Remove any plaintext camera recording left behind by an interrupted prior process.
        cacheDir.listFiles()
            ?.filter {
                it.name.startsWith("angiography-") && it.extension in setOf("mp4", "cae", "partial")
            }
            ?.forEach { it.delete() }
        setContent { CoronaryAiApp() }
    }
}

@Composable
private fun CoronaryAiApp() {
    MaterialTheme(colorScheme = darkColorScheme()) {
        var french by remember { mutableStateOf(CatheterFrench.F6) }
        var catheterPixels by remember { mutableStateOf("") }
        var vesselPixels by remember { mutableStateOf("") }
        var stenosisReferencePixels by remember { mutableStateOf("") }
        var stenosisMinimumLumenPixels by remember { mutableStateOf("") }
        var calibration by remember { mutableStateOf<CalibrationResult?>(null) }
        var imageQuality by remember { mutableStateOf(ImageQuality.UNKNOWN) }
        var geometryConfirmed by remember { mutableStateOf(false) }
        var measurement by remember { mutableStateOf<VesselMeasurement?>(null) }
        var inputError by remember { mutableStateOf<String?>(null) }
        var latestCapturedFrame by remember { mutableStateOf<CapturedFrame?>(null) }
        var originalCapturedFrame by remember { mutableStateOf<CapturedFrame?>(null) }
        var latestImportedMedia by remember { mutableStateOf<LocalMediaAsset?>(null) }
        var latestRecordedVideo by remember { mutableStateOf<File?>(null) }

        DisposableEffect(latestRecordedVideo) {
            onDispose { latestRecordedVideo?.delete() }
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
                Text("دستیار آفلاین آنژیوگرافی و تصمیم‌یار PCI", style = MaterialTheme.typography.titleMedium)

                CameraCapturePanel(
                    onFrameCaptured = { frame ->
                        latestImportedMedia = null
                        latestRecordedVideo = null
                        originalCapturedFrame = frame
                        latestCapturedFrame = frame
                        catheterPixels = ""
                        vesselPixels = ""
                        stenosisReferencePixels = ""
                        stenosisMinimumLumenPixels = ""
                        calibration = null
                        measurement = null
                        imageQuality = ImageQuality.UNKNOWN
                        geometryConfirmed = false
                        inputError = null
                    },
                    onVideoRecorded = { videoFile ->
                        latestImportedMedia = null
                        latestCapturedFrame = null
                        originalCapturedFrame = null
                        latestRecordedVideo = videoFile
                        catheterPixels = ""
                        vesselPixels = ""
                        stenosisReferencePixels = ""
                        stenosisMinimumLumenPixels = ""
                        calibration = null
                        measurement = null
                        imageQuality = ImageQuality.UNKNOWN
                        geometryConfirmed = false
                        inputError = null
                    }
                )
                MediaImportPanel { asset ->
                    latestImportedMedia = asset
                    latestRecordedVideo = null
                    latestCapturedFrame = null
                    originalCapturedFrame = null
                    catheterPixels = ""
                    vesselPixels = ""
                        stenosisReferencePixels = ""
                        stenosisMinimumLumenPixels = ""
                    calibration = null
                    measurement = null
                    imageQuality = ImageQuality.UNKNOWN
                    geometryConfirmed = false
                    inputError = null
                }
                latestRecordedVideo?.let { video ->
                    Text(
                        "ویدئوی رمزگذاری‌شده آماده پردازش: ${video.name} | ${video.length() / 1024} KB",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                latestImportedMedia?.let { asset ->
                    Text(
                        "منبع فعال برای مرحله بعدی پردازش: ${asset.displayName}",
                        style = MaterialTheme.typography.bodySmall
                    )
                }

                latestRecordedVideo?.let { encryptedVideo ->
                    key(encryptedVideo.absolutePath) {
                        VideoFrameReviewPanel(encryptedFile = encryptedVideo) { selectedFrame ->
                            originalCapturedFrame = selectedFrame
                            latestCapturedFrame = selectedFrame
                            catheterPixels = ""
                            vesselPixels = ""
                        stenosisReferencePixels = ""
                        stenosisMinimumLumenPixels = ""
                            calibration = null
                            measurement = null
                            imageQuality = ImageQuality.UNKNOWN
                            geometryConfirmed = false
                            inputError = null
                        }
                    }
                }
                latestImportedMedia?.takeIf { it.isVideo }?.uri?.let { videoUri ->
                    key(videoUri) {
                        VideoFrameReviewPanel(uri = videoUri) { selectedFrame ->
                            originalCapturedFrame = selectedFrame
                            latestCapturedFrame = selectedFrame
                            catheterPixels = ""
                            vesselPixels = ""
                        stenosisReferencePixels = ""
                        stenosisMinimumLumenPixels = ""
                            calibration = null
                            measurement = null
                            imageQuality = ImageQuality.UNKNOWN
                            geometryConfirmed = false
                            inputError = null
                        }
                    }
                }
                originalCapturedFrame?.let { original ->
                    DisposableEffect(original.bitmap) {
                        onDispose {
                            if (!original.bitmap.isRecycled) original.bitmap.recycle()
                        }
                    }
                }
                latestCapturedFrame?.let { frame ->
                    DisposableEffect(frame.bitmap, originalCapturedFrame?.bitmap) {
                        val isOriginalBitmap = frame.bitmap === originalCapturedFrame?.bitmap
                        onDispose {
                            if (!isOriginalBitmap && !frame.bitmap.isRecycled) frame.bitmap.recycle()
                        }
                    }
                    Text("فریم دریافت شد: ${frame.width} × ${frame.height}px | چرخش: ${frame.rotationDegrees}°")
                    Text("شناسه فریم: ${frame.id}", style = MaterialTheme.typography.bodySmall)
                    if (!frame.quantitativeMeasurementAllowed) {
                        Text(
                            "محدودیت ایمنی: جهت فریم ویدئویی هنوز اعتبارسنجی نشده؛ کالیبراسیون میلی‌متری و محاسبه قطر/تنگی برای این فریم غیرفعال است.",
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    Image(
                        bitmap = frame.bitmap.asImageBitmap(),
                        contentDescription = "فریم ثبت‌شده از دوربین برای پردازش تصویری",
                        modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp),
                        contentScale = ContentScale.Fit
                    )
                    originalCapturedFrame?.takeIf { frame.bitmap !== it.bitmap }?.let { original ->
                        OutlinedButton(
                            onClick = {
                                latestCapturedFrame = original
                                catheterPixels = ""
                                vesselPixels = ""
                        stenosisReferencePixels = ""
                        stenosisMinimumLumenPixels = ""
                                calibration = null
                                measurement = null
                                imageQuality = ImageQuality.UNKNOWN
                                geometryConfirmed = false
                                inputError = null
                            }
                        ) { Text("بازگشت به تصویر اصلی") }
                    }
                    ImageQualityReviewPanel(bitmap = frame.bitmap)
                    PixelRulerPanel(bitmap = frame.bitmap) { target, pixels ->
                        when (target) {
                            PixelMeasurementTarget.CATHETER -> {
                                catheterPixels = String.format(Locale.US, "%.2f", pixels)
                                calibration = null
                                measurement = null
                                inputError = null
                            }
                            PixelMeasurementTarget.VESSEL -> {
                                vesselPixels = String.format(Locale.US, "%.2f", pixels)
                                measurement = null
                            }
                            PixelMeasurementTarget.REFERENCE -> {
                                stenosisReferencePixels = String.format(Locale.US, "%.2f", pixels)
                            }
                            PixelMeasurementTarget.MINIMUM_LUMEN -> {
                                stenosisMinimumLumenPixels = String.format(Locale.US, "%.2f", pixels)
                            }
                        }
                    }
                    PerspectiveCorrectionPanel(
                        bitmap = frame.bitmap,
                        onCorrected = { corrected ->
                            latestCapturedFrame = frame.copy(
                                id = frame.id.substringBefore("-perspective-corrected") + "-perspective-corrected",
                                width = corrected.width,
                                height = corrected.height,
                                rotationDegrees = 0,
                                bitmap = corrected
                            )
                            catheterPixels = ""
                            vesselPixels = ""
                        stenosisReferencePixels = ""
                        stenosisMinimumLumenPixels = ""
                            calibration = null
                            measurement = null
                            imageQuality = ImageQuality.UNKNOWN
                            geometryConfirmed = false
                            inputError = null
                        }
                    )
                }

                ElevatedCard {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("۱. کالیبراسیون با کاتتر", style = MaterialTheme.typography.titleLarge)
                        Text("سایز کاتتر")
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            CatheterFrench.entries.forEach { size ->
                                FilterChip(
                                    selected = french == size,
                                    onClick = {
                                        french = size
                                        calibration = null
                                        measurement = null
                                    },
                                    label = { Text(size.label) }
                                )
                            }
                        }
                        Surface(
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            shape = MaterialTheme.shapes.medium
                        ) {
                            Column(Modifier.fillMaxWidth().padding(12.dp)) {
                                Text("قطر خارجی اسمی کاتتر", style = MaterialTheme.typography.labelMedium)
                                Text(
                                    String.format(Locale.US, "%.2f mm", french.outerDiameterMm),
                                    style = MaterialTheme.typography.headlineSmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer
                                )
                                Text("برای کاتتر ۶F مقدار مرجع ۲٫۰۰ میلی‌متر است.", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        OutlinedTextField(
                            value = catheterPixels,
                            onValueChange = {
                                catheterPixels = it
                                calibration = null
                                measurement = null
                                inputError = null
                            },
                            label = { Text("عرض کاتتر در همین فریم (px)") },
                            supportingText = { Text("این مقدار از تصویر اندازه‌گیری می‌شود؛ قطر واقعی کاتتر همان مقدار mm بالاست.") },
                            singleLine = true
                        )
                        Text(
                            "فریم کالیبراسیون: ${latestCapturedFrame?.id ?: "ابتدا یک فریم واقعی ثبت کنید."}",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Button(
                            enabled = latestCapturedFrame?.quantitativeMeasurementAllowed == true && catheterPixels.toDoubleOrNull()?.let { it.isFinite() && it > 0.0 } == true,
                            onClick = {
                                val px = catheterPixels.toDoubleOrNull()
                                calibration = if (px == null || latestCapturedFrame?.quantitativeMeasurementAllowed != true) {
                                    null
                                } else CatheterCalibration.calculate(french, px)
                                measurement = null
                                inputError = if (calibration == null) "ابتدا فریم واقعی ثبت کنید و عرض کاتتر را به‌صورت عدد مثبت وارد کنید." else null
                            }
                        ) { Text("ثبت کالیبراسیون") }
                        calibration?.let {
                            Text("مقیاس محاسباتی: ${String.format(Locale.US, "%.5f mm/px", it.mmPerPixel)}")
                            Text("این مقیاس فقط برای همان فریم معتبر است.", style = MaterialTheme.typography.bodySmall)
                        }
                        inputError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    }
                }

                ElevatedCard {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("۲. اندازه‌گیری قطر رگ", style = MaterialTheme.typography.titleLarge)
                        Text("این نسخه عرض پیکسلی را به‌صورت دستی دریافت می‌کند؛ هنوز تشخیص خودکار مرز رگ از تصویر پیاده‌سازی نشده است.", style = MaterialTheme.typography.bodySmall)
                        OutlinedTextField(
                            value = vesselPixels,
                            onValueChange = { vesselPixels = it; measurement = null },
                            label = { Text("عرض رگ اندازه‌گیری‌شده (px)") },
                            singleLine = true
                        )
                        Text(
                            "فریم اندازه‌گیری: ${latestCapturedFrame?.id ?: "ابتدا یک فریم واقعی ثبت کنید."}",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Text("کیفیت تصویر")
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            ImageQuality.entries.forEach { quality ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    RadioButton(
                                        selected = imageQuality == quality,
                                        onClick = { imageQuality = quality; measurement = null }
                                    )
                                    Text(
                                        when (quality) {
                                            ImageQuality.ACCEPTABLE -> "قابل قبول"
                                            ImageQuality.MOTION_OR_BLUR -> "تار یا دارای حرکت"
                                            ImageQuality.POOR_CONTRAST -> "کنتراست نامناسب"
                                            ImageQuality.OVEREXPOSED_OR_GLARE -> "نور شدید یا انعکاس"
                                            ImageQuality.UNKNOWN -> "نامشخص"
                                        }
                                    )
                                }
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = geometryConfirmed,
                                onCheckedChange = { geometryConfirmed = it; measurement = null }
                            )
                            Text("هندسه و شرایط تصویربرداری توسط کاربر متخصص بررسی شده است.")
                        }
                        Button(
                            enabled = calibration != null && latestCapturedFrame?.quantitativeMeasurementAllowed == true,
                            onClick = {
                                val px = vesselPixels.toDoubleOrNull()
                                measurement = if (px == null || calibration == null) {
                                    VesselMeasurement(
                                        frameId = latestCapturedFrame?.id.orEmpty(),
                                        diameterMm = null,
                                        status = MeasurementStatus.NOT_REPORTABLE,
                                        rejection = null
                                    )
                                } else {
                                    VesselMeasurementCalculator.calculate(
                                        vesselPixels = px,
                                        measurementFrameId = latestCapturedFrame?.id.orEmpty(),
                                        frameCalibration = FrameCalibration(
                                            frameId = latestCapturedFrame?.id.orEmpty(),
                                            calibration = calibration!!,
                                            imageGeometryConfirmed = geometryConfirmed
                                        ),
                                        imageQuality = imageQuality
                                    )
                                }
                            }
                        ) { Text("محاسبه قطر تخمینی") }

                        measurement?.let { result ->
                            Divider()
                            if (result.status == MeasurementStatus.ESTIMATED && result.diameterMm != null) {
                                Text(
                                    String.format(Locale.US, "قطر تخمینی رگ: %.2f mm", result.diameterMm),
                                    style = MaterialTheme.typography.titleLarge
                                )
                                Text("وضعیت: تخمینی — نیازمند بازبینی متخصص", color = MaterialTheme.colorScheme.error)
                            } else {
                                Text("اندازه‌گیری قابل گزارش نیست.", color = MaterialTheme.colorScheme.error)
                                Text(
                                    when (result.rejection) {
                                        com.coronaryai.domain.MeasurementRejection.INVALID_PIXEL_DIAMETER -> "عرض پیکسلی رگ نامعتبر است."
                                        com.coronaryai.domain.MeasurementRejection.DIFFERENT_FRAME -> "فریم کالیبراسیون با فریم اندازه‌گیری یکسان نیست."
                                        com.coronaryai.domain.MeasurementRejection.IMAGE_QUALITY_UNACCEPTABLE -> "کیفیت تصویر برای اندازه‌گیری کافی نیست."
                                        com.coronaryai.domain.MeasurementRejection.GEOMETRY_NOT_CONFIRMED -> "هندسه تصویربرداری تأیید نشده است."
                                        com.coronaryai.domain.MeasurementRejection.INVALID_CALIBRATION -> "کالیبراسیون معتبر نیست."
                                        null -> "ورودی عرض رگ را بررسی کنید."
                                    }
                                )
                            }
                        }
                    }
                }

                DiameterStenosisPanel(
                    frame = latestCapturedFrame,
                    calibration = calibration,
                    imageQuality = imageQuality,
                    geometryConfirmed = geometryConfirmed,
                    referencePixels = stenosisReferencePixels,
                    onReferencePixelsChange = { stenosisReferencePixels = it },
                    minimumLumenPixels = stenosisMinimumLumenPixels,
                    onMinimumLumenPixelsChange = { stenosisMinimumLumenPixels = it }
                )

                ElevatedCard {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("ماژول‌های در حال توسعه", style = MaterialTheme.typography.titleLarge)
                        Text("• دریافت تصویر از دوربین و فایل محلی")
                        Text("• کنترل خودکار تاری، حرکت، کنتراست و انعکاس")
                        Text("• تشخیص خودکار مرز عروق و ضایعات")
                        Text("• ثبت اقدامات، گزارش PDF و چاپ")
                    }
                }
                Surface(color = MaterialTheme.colorScheme.errorContainer, shape = MaterialTheme.shapes.medium) {
                    Text(
                        "نسخه آزمایشی است. این محاسبه دستی و تخمینی است و برای تصمیم‌گیری یا هدایت درمان بیمار قابل استفاده نیست. تشخیص و اندازه‌گیری باید با روش معتبر و توسط متخصص تأیید شود.",
                        Modifier.padding(14.dp),
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                }
                Text("پردازش محلی؛ بدون نیاز به اتصال اینترنت در زمان اجرا", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
