package com.coronaryai.imaging

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.min
import kotlin.math.roundToInt

@Composable
fun PerspectiveCorrectionPanel(
    bitmap: Bitmap,
    onCorrected: (Bitmap) -> Unit
) {
    val scope = rememberCoroutineScope()
    var corners by remember(bitmap) { mutableStateOf(emptyList<Point2D>()) }
    var correcting by remember(bitmap) { mutableStateOf(false) }
    var error by remember(bitmap) { mutableStateOf<String?>(null) }
    var status by remember(bitmap) { mutableStateOf<String?>(null) }
    val correctionJob = remember(bitmap) { mutableStateOf<Job?>(null) }

    DisposableEffect(bitmap) {
        onDispose { correctionJob.value?.cancel() }
    }

    ElevatedCard {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("اصلاح پرسپکتیو با چهار گوشه", style = MaterialTheme.typography.titleMedium)
            Text(
                "چهار گوشه محدوده موردنظر را به‌ترتیب ساعت‌گرد انتخاب کنید: بالا-چپ، بالا-راست، پایین-راست، پایین-چپ.",
                style = MaterialTheme.typography.bodySmall
            )
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(280.dp)
                    .pointerInput(bitmap, corners) {
                        detectTapGestures { tap ->
                            if (corners.size >= 4) return@detectTapGestures
                            val scale = min(
                                size.width.toDouble() / bitmap.width,
                                size.height.toDouble() / bitmap.height
                            )
                            val drawnWidth = bitmap.width * scale
                            val drawnHeight = bitmap.height * scale
                            val left = (size.width - drawnWidth) / 2.0
                            val top = (size.height - drawnHeight) / 2.0
                            val x = tap.x.toDouble() - left
                            val y = tap.y.toDouble() - top
                            if (x >= 0.0 && y >= 0.0 && x <= drawnWidth && y <= drawnHeight) {
                                corners = corners + Point2D(
                                    (x / scale).coerceIn(0.0, bitmap.width - 1.0),
                                    (y / scale).coerceIn(0.0, bitmap.height - 1.0)
                                )
                                error = null
                                status = null
                            }
                        }
                    }
            ) {
                val scale = min(
                    size.width / bitmap.width.toFloat(),
                    size.height / bitmap.height.toFloat()
                )
                val drawnWidth = (bitmap.width * scale).roundToInt()
                val drawnHeight = (bitmap.height * scale).roundToInt()
                val left = ((size.width - drawnWidth) / 2f).roundToInt()
                val top = ((size.height - drawnHeight) / 2f).roundToInt()
                drawImage(
                    image = bitmap.asImageBitmap(),
                    dstOffset = IntOffset(left, top),
                    dstSize = IntSize(drawnWidth, drawnHeight)
                )
                val selectedOffsets = corners.map { point ->
                    Offset(left + point.x.toFloat() * scale, top + point.y.toFloat() * scale)
                }
                selectedOffsets.zipWithNext().forEach { (start, end) ->
                    drawLine(Color.Yellow, start, end, strokeWidth = 3.dp.toPx())
                }
                if (selectedOffsets.size == 4) {
                    drawLine(Color.Yellow, selectedOffsets.last(), selectedOffsets.first(), strokeWidth = 3.dp.toPx())
                }
                selectedOffsets.forEachIndexed { index, point ->
                    drawCircle(Color.Yellow, radius = 9.dp.toPx(), center = point)
                    drawCircle(Color.Black, radius = 11.dp.toPx(), center = point, style = Stroke(width = 2.dp.toPx()))
                }
            }
            Text("گوشه‌های انتخاب‌شده: ${corners.size} از ۴")
            Button(
                enabled = corners.size == 4 && !correcting,
                onClick = {
                    val quad = ImageQuad(corners[0], corners[1], corners[2], corners[3])
                    correcting = true
                    error = null
                    status = null
                    // Snapshot on the main thread before the source frame can be disposed
                    // by a simultaneous source change. The expensive perspective transform
                    // still runs on Dispatchers.Default.
                    val sourceSnapshot = try {
                        check(!bitmap.isRecycled) { "تصویر منبع دیگر در دسترس نیست." }
                        bitmap.copy(Bitmap.Config.ARGB_8888, false)
                    } catch (memoryError: OutOfMemoryError) {
                        error = "حافظه کافی برای تهیه نسخه امن تصویر وجود ندارد."
                        null
                    } catch (exception: Exception) {
                        error = exception.localizedMessage ?: "کپی امن تصویر منبع ناموفق بود."
                        null
                    } ?: run {
                        error = error ?: "کپی امن تصویر منبع ناموفق بود."
                        correcting = false
                        return@Button
                    }

                    correctionJob.value = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                        var correctedOutput: Bitmap? = null
                        try {
                            val corrected = withContext(Dispatchers.Default) {
                                PerspectiveBitmapCorrector.correct(sourceSnapshot, quad).bitmap
                                    .also { correctedOutput = it }
                            }
                            onCorrected(corrected)
                            correctedOutput = null // Ownership transferred to the screen.
                            status = "تصویر اصلاح‌شده آماده شد. این تبدیل هندسی به‌تنهایی کالیبراسیون بالینی نیست."
                        } catch (cancellation: CancellationException) {
                            throw cancellation
                        } catch (exception: Exception) {
                            error = exception.localizedMessage ?: "اصلاح پرسپکتیو ناموفق بود."
                        } finally {
                            if (!sourceSnapshot.isRecycled) sourceSnapshot.recycle()
                            correctedOutput?.let { if (!it.isRecycled) it.recycle() }
                            if (currentCoroutineContext().isActive) correcting = false
                        }
                    }
                }
            ) {
                Text(if (correcting) "در حال اصلاح..." else "اصلاح پرسپکتیو")
            }
            OutlinedButton(
                enabled = corners.isNotEmpty() && !correcting,
                onClick = {
                    corners = emptyList()
                    error = null
                    status = null
                }
            ) {
                Text("پاک‌کردن گوشه‌ها")
            }
            status?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }
}
