package com.coronaryai.imaging

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

@Composable
fun ImageQualityReviewPanel(bitmap: Bitmap) {
    val scope = rememberCoroutineScope()
    var analyzing by remember(bitmap) { mutableStateOf(false) }
    var metrics by remember(bitmap) { mutableStateOf<ImageQualityMetrics?>(null) }
    var error by remember(bitmap) { mutableStateOf<String?>(null) }

    ElevatedCard {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("کنترل اولیه کیفیت تصویر", style = MaterialTheme.typography.titleMedium)
            Text(
                "این بررسی فنی و آزمایشی است؛ نتیجه آن تأیید کیفیت بالینی یا تشخیص پزشکی نیست.",
                style = MaterialTheme.typography.bodySmall
            )
            Button(
                enabled = !analyzing,
                onClick = {
                    analyzing = true
                    error = null
                    val maxSide = 512
                    val scale = minOf(
                        maxSide.toDouble() / bitmap.width,
                        maxSide.toDouble() / bitmap.height,
                        1.0
                    )
                    val targetWidth = (bitmap.width * scale).toInt().coerceAtLeast(3)
                    val targetHeight = (bitmap.height * scale).toInt().coerceAtLeast(3)
                    val analysisBitmap = try {
                        val scaled = Bitmap.createScaledBitmap(bitmap, targetWidth, targetHeight, true)
                        if (scaled === bitmap) {
                            bitmap.copy(Bitmap.Config.ARGB_8888, false)
                                ?: throw IllegalStateException("ساخت نسخه موقت برای بررسی کیفیت ناموفق بود.")
                        } else {
                            scaled
                        }
                    } catch (exception: Exception) {
                        analyzing = false
                        error = exception.localizedMessage ?: "آماده‌سازی تصویر برای بررسی کیفیت ناموفق بود."
                        return@Button
                    }

                    scope.launch {
                        try {
                            val result = withContext(Dispatchers.Default) {
                                ImageQualityAnalyzer.analyze(analysisBitmap)
                            }
                            metrics = result
                        } catch (exception: Exception) {
                            error = exception.localizedMessage ?: "بررسی کیفیت تصویر ناموفق بود."
                        } finally {
                            if (!analysisBitmap.isRecycled) analysisBitmap.recycle()
                            analyzing = false
                        }
                    }
                }
            ) {
                Text(if (analyzing) "در حال بررسی..." else "بررسی تاری، کنتراست و نور")
            }

            metrics?.let { result ->
                Text("تعداد نمونه‌های بررسی‌شده: ${result.sampledPixels}")
                Text("انحراف معیار روشنایی: ${String.format(Locale.US, "%.1f", result.luminanceStandardDeviation)}")
                Text("سهم نقاط بسیار روشن: ${String.format(Locale.US, "%.1f%%", result.brightPixelFraction * 100.0)}")
                Text("شاخص لبه/تاری: ${String.format(Locale.US, "%.1f", result.laplacianVariance)}")
                if (result.possibleLowContrast) Text("هشدار: احتمال کنتراست پایین")
                if (result.possibleGlare) Text("هشدار: احتمال انعکاس یا نواحی بیش‌ازحد روشن")
                if (result.possibleBlur) Text("هشدار: احتمال تاری یا جزئیات لبه‌ای ناکافی")
                if (!result.possibleLowContrast && !result.possibleGlare && !result.possibleBlur) {
                    Text("هشدار واضحی با این شاخص‌های آزمایشی دیده نشد؛ این نتیجه به معنی تأیید کیفیت بالینی نیست.")
                }
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }
}
