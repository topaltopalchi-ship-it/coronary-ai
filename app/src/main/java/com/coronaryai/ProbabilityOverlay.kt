package com.coronaryai

import android.graphics.Bitmap
import android.graphics.Color

/**
 * Research-only visualization: green = vessel-model probability,
 * red = stenosis-model probability. It is not a clinical contour.
 */
object ProbabilityOverlay {
    fun create(
        source: Bitmap,
        stenosis: StenozOnnxEngine.ProbabilityMap,
        vessels: StenozOnnxEngine.ProbabilityMap
    ): Bitmap {
        require(source.width == stenosis.width && source.height == stenosis.height)
        require(source.width == vessels.width && source.height == vessels.height)
        val width = source.width
        val height = source.height
        val pixels = IntArray(width * height)
        source.getPixels(pixels, 0, width, 0, 0, width, height)
        for (i in pixels.indices) {
            val vesselP = vessels.probabilities[i].coerceIn(0f, 1f)
            val stenosisP = stenosis.probabilities[i].coerceIn(0f, 1f)
            val greenAlpha = (vesselP * 105f).toInt()
            val redAlpha = (stenosisP * 170f).toInt()
            val base = pixels[i]
            val red = (Color.red(base) * (255 - redAlpha) +
                255 * redAlpha) / 255
            val green = (Color.green(base) * (255 - greenAlpha) +
                255 * greenAlpha) / 255
            pixels[i] = Color.rgb(red, green, Color.blue(base))
        }
        return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
    }
}
