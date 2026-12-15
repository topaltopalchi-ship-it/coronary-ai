package com.coronaryai.imaging

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Displays a generic class-index mask over the source image.
 * Class IDs are not anatomical or diagnostic labels.
 */
@Composable
fun ResearchSegmentationOverlayPanel(
    image: Bitmap,
    mask: SpatialSegmentationMask?,
    backgroundClassIndex: Int?,
    skeleton: BinarySkeletonGraph? = null,
    skeletonStatus: String? = null
) {
    if (mask == null) {
        Text(
            "ماسک قطعه‌بندی برای نمایش در دسترس نیست؛ ممکن است مدل بارگذاری نشده باشد یا هندسه تصویر قابل بازگردانی نباشد.",
            style = MaterialTheme.typography.bodySmall
        )
        return
    }

    if (mask.width != image.width || mask.height != image.height) {
        Text(
            "پوشش نمایش داده نشد: ابعاد ماسک با تصویر نمایشی یکسان نیست. برای جلوگیری از جابه‌جایی یا تحریف مختصات، هم‌پوشانی متوقف شد.",
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall
        )
        return
    }

    val compatibleSkeleton = skeleton?.takeIf {
        it.width == mask.width && it.height == mask.height
    }
    val skeletonGeometryMismatch = skeleton != null && compatibleSkeleton == null
    val overlay = produceState<Bitmap?>(initialValue = null, mask, backgroundClassIndex, compatibleSkeleton) {
        value = withContext(Dispatchers.Default) {
            renderClassIndexOverlay(mask, backgroundClassIndex, compatibleSkeleton)
        }
    }.value

    DisposableEffect(overlay) {
        onDispose {
            overlay?.let { if (!it.isRecycled) it.recycle() }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            "نمایش پژوهشی ماسک کلاس‌ها؛ این رنگ‌ها به معنی تشخیص رگ یا تنگی نیستند.",
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall
        )
        Box(modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp)) {
            Image(
                bitmap = image.asImageBitmap(),
                contentDescription = "تصویر اصلی آنژیوگرافی",
                modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp),
                contentScale = ContentScale.Fit
            )
            overlay?.takeUnless { it.isRecycled }?.let { rendered ->
                Image(
                    bitmap = rendered.asImageBitmap(),
                    contentDescription = "پوشش پژوهشی شناسه کلاس‌های قطعه‌بندی",
                    modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp),
                    contentScale = ContentScale.Fit
                )
            }
        }
        Text(
            "شناسه کلاس‌های خروجی: " + (0 until mask.classCount).joinToString("، ") { "کلاس $it" } +
                " | ابعاد ماسک: ${mask.width} × ${mask.height}",
            style = MaterialTheme.typography.bodySmall
        )
        if (compatibleSkeleton != null) {
            Text(
                "خط مرکزی پژوهشی با رنگ قرمز نمایش داده شده است؛ این مسیر، محور تشخیصی یا اندازه‌گیری میلی‌متری نیست.",
                style = MaterialTheme.typography.bodySmall
            )
        }
        if (skeletonGeometryMismatch) {
            Text(
                "خط مرکزی نمایش داده نشد: ابعاد آن با ماسک تصویر مطابقت ندارد.",
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall
            )
        }
        skeletonStatus?.let { status ->
            Text(status, style = MaterialTheme.typography.bodySmall)
        }
    }
}

private fun renderClassIndexOverlay(
    mask: SpatialSegmentationMask,
    backgroundClassIndex: Int?,
    skeleton: BinarySkeletonGraph?
): Bitmap {
    val colors = intArrayOf(
        0x6600BCD4,
        0x8066BB6A.toInt(),
        0x80FFB300.toInt(),
        0x80AB47BC.toInt(),
        0x80EF5350.toInt(),
        0x8029B6F6.toInt(),
        0x80D4E157.toInt(),
        0x807E57C2.toInt()
    )
    val pixels = IntArray(mask.classIndexByPixel.size)
    for (index in mask.classIndexByPixel.indices) {
        val classIndex = mask.classIndexByPixel[index]
        pixels[index] = if (classIndex == backgroundClassIndex) {
            android.graphics.Color.TRANSPARENT
        } else {
            colors[classIndex % colors.size]
        }
    }
    if (skeleton != null && skeleton.width == mask.width && skeleton.height == mask.height) {
        val centerlineColor = 0xFFFF1744.toInt()
        skeleton.skeletonPixels.forEach { point ->
            if (point.x in 0 until mask.width && point.y in 0 until mask.height) {
                pixels[point.y * mask.width + point.x] = centerlineColor
            }
        }
    }
    return Bitmap.createBitmap(pixels, mask.width, mask.height, Bitmap.Config.ARGB_8888)
}
