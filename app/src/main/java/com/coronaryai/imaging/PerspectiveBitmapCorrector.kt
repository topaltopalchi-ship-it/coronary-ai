package com.coronaryai.imaging

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Corrects perspective from a user-selected four-corner region.
 *
 * The returned bitmap is newly allocated and owned by the caller.
 * This operation is a geometric image transform, not a clinical calibration.
 */
object PerspectiveBitmapCorrector {
    const val DEFAULT_MAX_DIMENSION = 3072

    data class Result(
        val bitmap: Bitmap,
        val sourceToOutput: ProjectiveTransform,
        val outputWidth: Int,
        val outputHeight: Int
    )

    fun correct(
        source: Bitmap,
        corners: ImageQuad,
        maxDimension: Int = DEFAULT_MAX_DIMENSION
    ): Result {
        require(!source.isRecycled) { "Source bitmap has already been recycled." }
        require(maxDimension in 64..8192) { "Maximum output dimension must be between 64 and 8192." }

        val points = corners.pointsClockwise()
        points.forEach { point ->
            require(
                point.x >= 0.0 && point.y >= 0.0 &&
                    point.x <= source.width - 1.0 && point.y <= source.height - 1.0
            ) { "Selected corners must lie inside the source image." }
        }

        val top = distance(points[0], points[1])
        val right = distance(points[1], points[2])
        val bottom = distance(points[3], points[2])
        val left = distance(points[0], points[3])
        val estimatedWidth = ((top + bottom) / 2.0).roundToInt().coerceAtLeast(2)
        val estimatedHeight = ((left + right) / 2.0).roundToInt().coerceAtLeast(2)
        val scale = minOf(
            1.0,
            maxDimension.toDouble() / estimatedWidth,
            maxDimension.toDouble() / estimatedHeight
        )
        val outputWidth = (estimatedWidth * scale).roundToInt().coerceAtLeast(2)
        val outputHeight = (estimatedHeight * scale).roundToInt().coerceAtLeast(2)

        val transform = ProjectiveTransform.fromQuadToRectangle(
            corners,
            outputWidth - 1,
            outputHeight - 1
        )

        val sourcePoints = floatArrayOf(
            points[0].x.toFloat(), points[0].y.toFloat(),
            points[1].x.toFloat(), points[1].y.toFloat(),
            points[2].x.toFloat(), points[2].y.toFloat(),
            points[3].x.toFloat(), points[3].y.toFloat()
        )
        val destinationPoints = floatArrayOf(
            0f, 0f,
            (outputWidth - 1).toFloat(), 0f,
            (outputWidth - 1).toFloat(), (outputHeight - 1).toFloat(),
            0f, (outputHeight - 1).toFloat()
        )
        val matrix = Matrix()
        check(matrix.setPolyToPoly(sourcePoints, 0, destinationPoints, 0, 4)) {
            "Android could not construct the perspective transform."
        }

        val output = Bitmap.createBitmap(outputWidth, outputHeight, Bitmap.Config.ARGB_8888)
        var ownershipTransferred = false
        try {
            val canvas = Canvas(output)
            canvas.drawColor(android.graphics.Color.BLACK)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
            canvas.drawBitmap(source, matrix, paint)
            val result = Result(output, transform, outputWidth, outputHeight)
            ownershipTransferred = true
            return result
        } finally {
            // Also release the partially rendered bitmap if a fatal allocation/rendering
            // error (including OutOfMemoryError) escapes the transform.
            if (!ownershipTransferred && !output.isRecycled) output.recycle()
        }
    }

    private fun distance(first: Point2D, second: Point2D): Double =
        hypot(second.x - first.x, second.y - first.y)
}
