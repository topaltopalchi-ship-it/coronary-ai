package com.coronaryai

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

enum class PixelMeasurementTarget(val label: String) {
    CATHETER("عرض کاتتر"),
    VESSEL("قطر رگ")
}

/**
 * Manual two-point ruler over the active frame. Coordinates are returned in
 * source-image pixels, not display pixels or millimeters.
 */
@Composable
fun PixelRulerPanel(
    bitmap: Bitmap,
    onMeasurement: (PixelMeasurementTarget, Double) -> Unit
) {
    var target by remember(bitmap) { mutableStateOf(PixelMeasurementTarget.CATHETER) }
    var points by remember(bitmap) { mutableStateOf(emptyList<Offset>()) }
    val distancePixels = if (points.size == 2) {
        hypot(
            (points[1].x - points[0].x).toDouble(),
            (points[1].y - points[0].y).toDouble()
        )
    } else null

    ElevatedCard {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("خط‌کش دستی روی تصویر", style = MaterialTheme.typography.titleMedium)
            Text(
                "نوع اندازه‌گیری را انتخاب کنید، سپس دو سر قطر را روی همان تصویر لمس کنید. خروجی برحسب پیکسلِ تصویر اصلی است.",
                style = MaterialTheme.typography.bodySmall
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PixelMeasurementTarget.entries.forEach { option ->
                    FilterChip(
                        selected = target == option,
                        onClick = {
                            target = option
                            points = emptyList()
                        },
                        label = { Text(option.label) }
                    )
                }
            }
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(260.dp)
                    .pointerInput(bitmap, points) {
                        detectTapGestures { tap ->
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
                                val nextPoint = Offset((x / scale).toFloat(), (y / scale).toFloat())
                                points = if (points.size >= 2) listOf(nextPoint) else points + nextPoint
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
                val screenPoints = points.map {
                    Offset(left + it.x * scale, top + it.y * scale)
                }
                if (screenPoints.size == 2) {
                    drawLine(Color.Yellow, screenPoints[0], screenPoints[1], strokeWidth = 3.dp.toPx())
                }
                screenPoints.forEach {
                    drawCircle(Color.Yellow, radius = 7.dp.toPx(), center = it)
                    drawCircle(Color.Black, radius = 9.dp.toPx(), center = it, style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
                }
            }
            Text("نقاط انتخاب‌شده: ${points.size} از ۲")
            distancePixels?.let {
                Text(
                    "فاصله پیکسلی: ${String.format(java.util.Locale.US, "%.2f", it)} px",
                    style = MaterialTheme.typography.titleMedium
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    enabled = distancePixels != null && distancePixels.isFinite() && distancePixels > 0.0,
                    onClick = {
                        val distance = distancePixels ?: return@Button
                        onMeasurement(target, distance)
                        points = emptyList()
                    }
                ) { Text("ثبت در فیلد اندازه‌گیری") }
                OutlinedButton(
                    enabled = points.isNotEmpty(),
                    onClick = { points = emptyList() }
                ) { Text("پاک‌کردن نقاط") }
            }
            Text(
                "این ابزار فقط فاصله دوبعدی روی تصویر را می‌سنجد؛ به‌تنهایی قطر واقعی برحسب میلی‌متر یا صحت بالینی را تعیین نمی‌کند.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error
            )
        }
    }
}
