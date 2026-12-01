package com.coronaryai.imaging

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect

/**
 * Converts a complete angiography frame into the runtime's FLOAT32 NHWC RGB contract.
 * Aspect ratio is preserved with black letterboxing; the source bitmap is never modified.
 */
object CoronaryFramePreprocessor {
    const val MAX_SIDE = 2048
    const val MAX_PIXELS = 1_048_576L

    fun prepare(
        source: Bitmap,
        targetWidth: Int,
        targetHeight: Int,
        provenance: FrameProvenance
    ): ModelTensor {
        require(!source.isRecycled) { "Source frame has been recycled" }
        require(source.width > 0 && source.height > 0)
        require(
            provenance.originalWidth == source.width &&
                provenance.originalHeight == source.height
        ) {
            "Frame provenance dimensions must match the bitmap coordinate system"
        }
        require(targetWidth in 16..MAX_SIDE && targetHeight in 16..MAX_SIDE)
        val pixelCount = targetWidth.toLong() * targetHeight
        require(pixelCount <= MAX_PIXELS) { "Requested model input is too large" }

        val scale = minOf(
            targetWidth.toDouble() / source.width,
            targetHeight.toDouble() / source.height
        )
        val scaledWidth = (source.width * scale).toInt().coerceIn(1, targetWidth)
        val scaledHeight = (source.height * scale).toInt().coerceIn(1, targetHeight)
        val left = (targetWidth - scaledWidth) / 2
        val top = (targetHeight - scaledHeight) / 2

        val canvasBitmap = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(canvasBitmap)
            canvas.drawColor(Color.BLACK)
            val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
            canvas.drawBitmap(
                source,
                null,
                Rect(left, top, left + scaledWidth, top + scaledHeight),
                paint
            )
            val pixels = IntArray(pixelCount.toInt())
            canvasBitmap.getPixels(pixels, 0, targetWidth, 0, 0, targetWidth, targetHeight)
            val rgb = FloatArray(pixelCount.toInt() * 3)
            var output = 0
            for (pixel in pixels) {
                rgb[output++] = ((pixel ushr 16) and 0xFF) / 255f
                rgb[output++] = ((pixel ushr 8) and 0xFF) / 255f
                rgb[output++] = (pixel and 0xFF) / 255f
            }
            val transform = FrameCoordinateTransform(
                sourceWidth = source.width,
                sourceHeight = source.height,
                modelInputWidth = targetWidth,
                modelInputHeight = targetHeight,
                scaledContentWidth = scaledWidth,
                scaledContentHeight = scaledHeight,
                paddingLeft = left,
                paddingTop = top
            )
            return ModelTensor(
                targetWidth,
                targetHeight,
                rgb,
                provenance.copy(preprocessingTransform = transform)
            )
        } finally {
            canvasBitmap.recycle()
        }
    }
}
