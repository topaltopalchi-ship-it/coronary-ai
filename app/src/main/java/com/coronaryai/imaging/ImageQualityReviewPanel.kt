package com.coronaryai.imaging

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

@Composable
fun ImageQualityReviewPanel(bitmap: Bitmap) {
    var analyzing by remember(bitmap) { mutableStateOf(true) }
    var metrics by remember(bitmap) { mutableStateOf<ImageQualityMetrics?>(null) }
    var error by remember(bitmap) { mutableStateOf<String?>(null) }

    LaunchedEffect(bitmap) {
        analyzing = true
        error = null
        try {
            val result = withContext(Dispatchers.Default) {
                val maxSide = 512
                val scale = minOf(
                    maxSide.toDouble() / bitmap.width,
                    maxSide.toDouble() / bitmap.height,
                    1.0
                )
                val targetWidth = (bitmap.width * scale).toInt().coerceAtLeast(3)
                val targetHeight = (bitmap.height * scale).toInt().coerceAtLeast(3)
                val analysisBitmap = if (targetWidth == bitmap.width && targetHeight == bitmap.height) {
                    bitmap.copy(Bitmap.Config.ARGB_8888, false)
                        ?: throw IllegalStateException("ساخت نسخه موقت برای بررسی کیفیت ناموفق بود.")
                } else {
                    Bitmap.createScaledBitmap(bitmap, targetWidth, targetHeight, true)
                }
                try {
                    ImageQualityAnalyzer.analyze(analysisBitmap)
                } finally {
                    if (!analysisBitmap.isRecycled) analysisBitmap.recycle()
                }
            }
            metrics = result
        } catch (exception: Exception) {
            error = exception.localizedMessage ?: "بررسی کیفیت تصویر ناموفق بود."
        } finally {
            analyzing = false
        }
    }

    ElevatedCard {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("کنترل خودکار کیفیت تصویر", style = MaterialTheme.typography.titleMedium)
            Text(
                "این بررسی فنی و آزمایشی است؛ نتیجه آن تأیید کیفیت بالینی یا تشخیص پزشکی نیست.",
                style = MaterialTheme.typography.bodySmall
            )
            if (analyzing) Text("بررسی خودکار تاری، کنتراست و نور در حال انجام است...")
            metrics?.let { result ->
                Text("تعداد نمونه‌های بررسی‌شده: ${result.sampledPixels}")
                Text("انحراف معیار روشنایی: ${String.format(Locale.US, "%.1f", result.luminanceStandardDeviation)}")
                Text("سهم نقاط بسیار روشن: ${String.format(Locale.US, "%.1f%%", result.brightPixelFraction * 100.0)}")
                Text("شاخص لبه/تاری: ${String.format(Locale.US, "%.1f", result.laplacianVariance)}")
                if (result.possibleLowContrast) Text("هشدار: احتمال کنتراست پایین")
                if (result.possibleGlare) Text("هشدار: احتمال انعکاس یا نواحی بیش‌ازحد روشن")
                if (result.possibleBlur) Text("هشدار: احتمال تاری یا جزئیات لبه‌ای ناکافی")
                if (!result.possibleLowContrast && !result.possibleGlare && !result.possibleBlur) {
                    Text("با این شاخص‌های آزمایشی هشدار واضحی دیده نشد؛ این نتیجه به معنی تأیید کیفیت بالینی نیست.")
                }
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }
}
