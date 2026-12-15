package com.coronaryai.media

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import com.coronaryai.camera.CapturedFrame
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun LocalImageReviewPanel(uri: Uri, onFrameSelected: (CapturedFrame) -> Unit) {
    val context = LocalContext.current
    var bitmap by remember(uri) { mutableStateOf<Bitmap?>(null) }
    var loading by remember(uri) { mutableStateOf(true) }
    var status by remember(uri) { mutableStateOf("تصویر محلی به‌صورت خودکار در حال آماده‌سازی است...") }
    var metadata by remember(uri) { mutableStateOf<LocalImageMetadata?>(null) }
    var metadataStatus by remember(uri) { mutableStateOf<String?>(null) }
    var preparedFrame by remember(uri) { mutableStateOf<CapturedFrame?>(null) }
    var zoom by remember(uri) { mutableFloatStateOf(1f) }
    var panX by remember(uri) { mutableFloatStateOf(0f) }
    var panY by remember(uri) { mutableFloatStateOf(0f) }
    var primaryAngleText by remember(uri) { mutableStateOf("") }
    var secondaryAngleText by remember(uri) { mutableStateOf("") }
    var projectionLabelText by remember(uri) { mutableStateOf("") }

    LaunchedEffect(uri) {
        var decoded: Bitmap? = null
        loading = true
        status = "در حال خواندن خودکار تصویر محلی..."
        try {
            val metadataResult = withContext(Dispatchers.IO) {
                runCatching { LocalImageMetadataReader.read(context.contentResolver, uri) }
            }
            metadata = metadataResult.getOrNull()
            metadataStatus = metadataResult.exceptionOrNull()?.let { "مشخصات/هش تصویر قابل ثبت نبود: ${it.localizedMessage ?: "خطای خواندن"}" }
            val sourceImageId = stableLocalImageSourceId(
                metadataResult.getOrNull()?.sha256,
                uri.lastPathSegment ?: "selected"
            )

            var decodedSourceWidth: Int? = null
            var decodedSourceHeight: Int? = null
            val loadedBitmap = withContext(Dispatchers.IO) {
                require(Build.VERSION.SDK_INT >= 28) {
                    "خواندن تصویر به Android 9 یا بالاتر نیاز دارد."
                }
                val source = ImageDecoder.createSource(context.contentResolver, uri)
                ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    val width = info.size.width
                    val height = info.size.height
                    decodedSourceWidth = width
                    decodedSourceHeight = height
                    val scale = minOf(2048.0 / width, 2048.0 / height, 1.0)
                    if (scale < 1.0) {
                        decoder.setTargetSize(
                            (width * scale).toInt().coerceAtLeast(1),
                            (height * scale).toInt().coerceAtLeast(1)
                        )
                    }
                }
            }
            decoded = loadedBitmap
            val frameBitmap = loadedBitmap.copy(Bitmap.Config.ARGB_8888, false)
                ?: error("کپی امن تصویر برای تحلیل ناموفق بود.")
            preparedFrame = CapturedFrame(
                id = sourceImageId,
                width = loadedBitmap.width,
                height = loadedBitmap.height,
                rotationDegrees = 0,
                timestampNanos = null,
                bitmap = frameBitmap,
                quantitativeMeasurementAllowed = false,
                originalSourceWidth = decodedSourceWidth,
                originalSourceHeight = decodedSourceHeight
            )
            bitmap = loadedBitmap
            status = "تصویر به‌صورت خودکار بارگذاری و برای تحلیل فنی ارسال شد؛ اندازه‌گیری کمی از این ورودی فعال نیست."
            decoded = null // The displayed bitmap is now owned by this composable.
        } catch (error: Exception) {
            decoded?.let { if (!it.isRecycled) it.recycle() }
            status = "خواندن خودکار تصویر ناموفق بود: ${error.localizedMessage ?: "فرمت پشتیبانی نمی‌شود"}"
        } finally {
            loading = false
        }
    }

    DisposableEffect(bitmap) {
        val ownedBitmap = bitmap
        onDispose {
            ownedBitmap?.let { if (!it.isRecycled) it.recycle() }
        }
    }

    // The review panel owns this prepared bitmap. Each callback receives a fresh copy
    // because the parent owns and recycles every delivered frame.
    DisposableEffect(preparedFrame) {
        val ownedFrameBitmap = preparedFrame?.bitmap
        onDispose {
            ownedFrameBitmap?.let { if (!it.isRecycled) it.recycle() }
        }
    }

    LaunchedEffect(preparedFrame, primaryAngleText, secondaryAngleText, projectionLabelText) {
        val frame = preparedFrame ?: return@LaunchedEffect
        val callbackBitmap = frame.bitmap.copy(Bitmap.Config.ARGB_8888, false)
            ?: run {
                status = "کپی امن تصویر برای ثبت زاویه‌ها ناموفق بود."
                return@LaunchedEffect
            }
        onFrameSelected(
            frame.copy(
                bitmap = callbackBitmap,
                sourcePrimaryAngleDegrees = parseCArmAngleDegrees(primaryAngleText),
                sourceSecondaryAngleDegrees = parseCArmAngleDegrees(secondaryAngleText),
                sourceViewIdentifier = projectionLabelText.trim().takeIf { it.isNotEmpty() }
            )
        )
    }

    ElevatedCard {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("ورود خودکار تصویر ثابت", style = MaterialTheme.typography.titleLarge)
            Text(
                "تصویر بدون نیاز به دکمه یا انتخاب دستی خوانده می‌شود؛ ضلع بزرگ‌تر حداکثر ۲۰۴۸ پیکسل خواهد بود.",
                style = MaterialTheme.typography.bodySmall
            )
            metadata?.let { details ->
                Text("نام فایل: ${details.displayName}", style = MaterialTheme.typography.bodySmall)
                Text("نوع: ${details.mimeType} | ابعاد اصلی: ${details.originalWidth ?: "؟"} × ${details.originalHeight ?: "؟"}", style = MaterialTheme.typography.bodySmall)
                Text("حجم: ${details.sizeBytes?.let { String.format(java.util.Locale.US, "%.2f MB", it / (1024.0 * 1024.0)) } ?: "نامشخص"}", style = MaterialTheme.typography.bodySmall)
                Text("SHA-256: ${details.sha256}", style = MaterialTheme.typography.bodySmall)
                Text("زمان ورود محلی (epoch ms): ${details.importedAtEpochMillis}", style = MaterialTheme.typography.bodySmall)
            }
            Text("زاویه‌های دستگاه فقط در صورت اطلاع دقیق وارد شوند؛ نرم‌افزار آن‌ها را از تصویر حدس نمی‌زند.", style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(
                value = primaryAngleText,
                onValueChange = { primaryAngleText = it },
                label = { Text("زاویه اصلی C-arm (درجه)؛ اختیاری") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = secondaryAngleText,
                onValueChange = { secondaryAngleText = it },
                label = { Text("زاویه ثانویه C-arm (درجه)؛ اختیاری") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = projectionLabelText,
                onValueChange = { projectionLabelText = it },
                label = { Text("برچسب نما (مثلاً RAO / LAO؛ اختیاری)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            metadataStatus?.let {
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
            bitmap?.let { image ->
                Text(
                    "برای بزرگ‌نمایی دو انگشت را باز کنید؛ با کشیدن تصویر، ناحیه موردنظر را جابه‌جا کنید.",
                    style = MaterialTheme.typography.bodySmall
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 220.dp, max = 360.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .clipToBounds()
                ) {
                    Image(
                        bitmap = image.asImageBitmap(),
                        contentDescription = "تصویر آنژیوگرافی؛ بزرگ‌نمایی و جابه‌جایی با لمس",
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 220.dp, max = 360.dp)
                            .pointerInput(image) {
                                detectTransformGestures { _, pan, zoomChange, _ ->
                                    val nextZoom = (zoom * zoomChange).coerceIn(1f, 6f)
                                    zoom = nextZoom
                                    if (nextZoom <= 1f) {
                                        panX = 0f
                                        panY = 0f
                                    } else {
                                        panX += pan.x
                                        panY += pan.y
                                    }
                                }
                            }
                            .graphicsLayer {
                                scaleX = zoom
                                scaleY = zoom
                                translationX = panX
                                translationY = panY
                            },
                        contentScale = ContentScale.Fit
                    )
                }
                TextButton(
                    onClick = {
                        zoom = 1f
                        panX = 0f
                        panY = 0f
                    },
                    modifier = Modifier.padding(top = 2.dp)
                ) { Text("بازنشانی بزرگ‌نمایی") }
            }
            Text(
                if (loading) "در حال آماده‌سازی..." else status,
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}


/** Parses explicitly entered C-arm angles; absent or invalid values remain unknown. */
internal fun parseCArmAngleDegrees(value: String): Double? =
    value.trim().toDoubleOrNull()?.takeIf { it.isFinite() && it in -180.0..180.0 }
