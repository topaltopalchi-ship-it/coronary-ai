package com.coronaryai.media

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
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
import com.coronaryai.camera.CapturedFrame
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun LocalImageReviewPanel(uri: Uri, onFrameSelected: (CapturedFrame) -> Unit) {
    val context = LocalContext.current
    var bitmap by remember(uri) { mutableStateOf<Bitmap?>(null) }
    var loading by remember(uri) { mutableStateOf(true) }
    var status by remember(uri) { mutableStateOf("تصویر محلی به‌صورت خودکار در حال آماده‌سازی است...") }

    LaunchedEffect(uri) {
        var decoded: Bitmap? = null
        loading = true
        status = "در حال خواندن خودکار تصویر محلی..."
        try {
            val loadedBitmap = withContext(Dispatchers.IO) {
                require(Build.VERSION.SDK_INT >= 28) {
                    "خواندن تصویر به Android 9 یا بالاتر نیاز دارد."
                }
                val source = ImageDecoder.createSource(context.contentResolver, uri)
                ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    val width = info.size.width
                    val height = info.size.height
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
            onFrameSelected(
                CapturedFrame(
                    id = "local-image-${uri.lastPathSegment ?: "selected"}",
                    width = loadedBitmap.width,
                    height = loadedBitmap.height,
                    rotationDegrees = 0,
                    timestampNanos = 0L,
                    bitmap = frameBitmap,
                    quantitativeMeasurementAllowed = false
                )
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
            bitmap?.let { image ->
                Image(
                    bitmap = image.asImageBitmap(),
                    contentDescription = "تصویر آنژیوگرافی واردشده",
                    modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp),
                    contentScale = ContentScale.Fit
                )
            }
            Text(
                if (loading) "در حال آماده‌سازی..." else status,
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}
