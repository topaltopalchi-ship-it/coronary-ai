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
    CATHETER("عرض کاتتر برای کالیبراسیون"),
    VESSEL("قطر رگ"),
    REFERENCE("قطر مرجع برای تنگی"),
    MINIMUM_LUMEN("حداقل قطر مجرا")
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
    var points by remember(bitmap) { mutableStateOf(emptyList<PixelRulerPoint>()) }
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
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                PixelMeasurementTarget.entries.chunked(2).forEach { options ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        options.forEach { option ->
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
                }
            }
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(260.dp)
                    .pointerInput(bitmap, points) {
                        val layout = PixelRulerLayout.fitCenter(
                            size.width.toFloat(), size.height.toFloat(),
                            bitmap.width, bitmap.height
                        ) ?: return@pointerInput
                        detectTapGestures { tap ->
                            layout.mapTouch(tap.x, tap.y)?.let { nextPoint ->
                                points = if (points.size >= 2) listOf(nextPoint) else points + nextPoint
                            }
                        }
                    }
            ) {
                val layout = PixelRulerLayout.fitCenter(
                    size.width, size.height, bitmap.width, bitmap.height
                ) ?: return@Canvas
                drawImage(
                    image = bitmap.asImageBitmap(),
                    dstOffset = IntOffset(layout.left.roundToInt(), layout.top.roundToInt()),
                    dstSize = IntSize(layout.width.roundToInt(), layout.height.roundToInt())
                )
                val screenPoints = points.map {
                    val mapped = layout.toCanvas(it)
                    Offset(mapped.x, mapped.y)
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
