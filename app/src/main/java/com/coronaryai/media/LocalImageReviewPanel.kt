package com.coronaryai.media

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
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
import com.coronaryai.camera.CapturedFrame
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

@Composable
fun LocalImageReviewPanel(uri: Uri, onFrameSelected: (CapturedFrame) -> Unit) {
    val context = LocalContext.current
    val mainExecutor = remember(context) { ContextCompat.getMainExecutor(context) }
    val worker = remember { Executors.newSingleThreadExecutor() }
    val active = remember { AtomicBoolean(true) }
    var bitmap by remember(uri) { mutableStateOf<Bitmap?>(null) }
    var loading by remember(uri) { mutableStateOf(false) }
    var status by remember(uri) { mutableStateOf("برای آماده‌سازی تصویر محلی، دکمه را بزنید.") }

    DisposableEffect(worker) {
        active.set(true)
        onDispose {
            active.set(false)
            worker.shutdownNow()
            bitmap?.let { if (!it.isRecycled) it.recycle() }
        }
    }

    ElevatedCard {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("بازبینی تصویر ثابت", style = MaterialTheme.typography.titleLarge)
            Text(
                "تصویر از حافظه محلی خوانده می‌شود؛ برای جلوگیری از مصرف بیش از حد حافظه، ضلع بزرگ‌تر حداکثر ۲۰۴۸ پیکسل خواهد بود.",
                style = MaterialTheme.typography.bodySmall
            )
            Button(
                enabled = !loading && bitmap == null,
                onClick = {
                    loading = true
                    status = "در حال خواندن تصویر..."
                    worker.execute {
                        var decoded: Bitmap? = null
                        try {
                            require(Build.VERSION.SDK_INT >= 28) { "خواندن تصویر به Android 9 یا بالاتر نیاز دارد." }
                            val source = ImageDecoder.createSource(context.contentResolver, uri)
                            decoded = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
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
                            mainExecutor.execute {
                                if (active.get()) {
                                    bitmap = decoded
                                    status = "تصویر آماده بازبینی است؛ اندازه‌گیری کمی و میلی‌متری از این ورودی فعال نیست."
                                    decoded = null
                                    loading = false
                                } else {
                                    decoded?.recycle()
                                }
                            }
                        } catch (error: Exception) {
                            decoded?.recycle()
                            mainExecutor.execute {
                                if (active.get()) {
                                    loading = false
                                    status = "خواندن تصویر ناموفق بود: ${error.localizedMessage ?: "فرمت پشتیبانی نمی‌شود"}"
                                }
                            }
                        }
                    }
                }
            ) { Text("باز کردن تصویر") }

            bitmap?.let { image ->
                Image(
                    bitmap = image.asImageBitmap(),
                    contentDescription = "تصویر آنژیوگرافی واردشده",
                    modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp),
                    contentScale = ContentScale.Fit
                )
                Button(onClick = {
                    onFrameSelected(
                        CapturedFrame(
                            id = "local-image-${uri.lastPathSegment ?: "selected"}",
                            width = image.width,
                            height = image.height,
                            rotationDegrees = 0,
                            timestampNanos = 0L,
                            bitmap = image,
                            quantitativeMeasurementAllowed = false
                        )
                    )
                    status = "تصویر به بخش بازبینی فریم منتقل شد."
                }) { Text("استفاده از تصویر در بازبینی") }
            }
            Text(status, style = MaterialTheme.typography.bodySmall)
        }
    }
}
