package com.coronaryai.imaging

import kotlin.math.abs

/** A point in source-image pixel coordinates. */
data class Point2D(val x: Double, val y: Double) {
    init {
        require(x.isFinite() && y.isFinite()) { "Point coordinates must be finite." }
    }
}

/**
 * Four source-image corners in clockwise order:
 * top-left, top-right, bottom-right, bottom-left.
 */
data class ImageQuad(
    val topLeft: Point2D,
    val topRight: Point2D,
    val bottomRight: Point2D,
    val bottomLeft: Point2D
) {
    fun pointsClockwise(): List<Point2D> =
        listOf(topLeft, topRight, bottomRight, bottomLeft)
}

/** 3x3 projective transform with normalized bottom-right coefficient = 1. */
data class ProjectiveTransform internal constructor(
    val a: Double,
    val b: Double,
    val c: Double,
    val d: Double,
    val e: Double,
    val f: Double,
    val g: Double,
    val h: Double
) {
    fun map(point: Point2D): Point2D {
        val denominator = g * point.x + h * point.y + 1.0
        require(abs(denominator) > SINGULAR_EPSILON) {
            "Point maps to infinity under this transform."
        }
        return Point2D(
            (a * point.x + b * point.y + c) / denominator,
            (d * point.x + e * point.y + f) / denominator
        )
    }

    fun inverse(): ProjectiveTransform {
        val m00 = a; val m01 = b; val m02 = c
        val m10 = d; val m11 = e; val m12 = f
        val m20 = g; val m21 = h; val m22 = 1.0
        val c00 = m11 * m22 - m12 * m21
        val c01 = m12 * m20 - m10 * m22
        val c02 = m10 * m21 - m11 * m20
        val c10 = m02 * m21 - m01 * m22
        val c11 = m00 * m22 - m02 * m20
        val c12 = m01 * m20 - m00 * m21
        val c20 = m01 * m12 - m02 * m11
        val c21 = m02 * m10 - m00 * m12
        val c22 = m00 * m11 - m01 * m10
        val determinant = m00 * c00 + m01 * c01 + m02 * c02
        require(abs(determinant) > SINGULAR_EPSILON) { "Transform is not invertible." }
        val scale = 1.0 / determinant
        val values = listOf(
            c00 * scale, c10 * scale, c20 * scale,
            c01 * scale, c11 * scale, c21 * scale,
            c02 * scale, c12 * scale, c22 * scale
        )
        require(abs(values[8]) > SINGULAR_EPSILON) {
            "Inverse transform cannot be normalized in this coordinate representation."
        }
        val normalized = values.map { it / values[8] }
        return ProjectiveTransform(
            normalized[0], normalized[1], normalized[2],
            normalized[3], normalized[4], normalized[5],
            normalized[6], normalized[7]
        )
    }

    companion object {
        private const val SINGULAR_EPSILON = 1e-10

        /**
         * Builds a perspective transform mapping the selected source quadrilateral
         * to the full destination rectangle [0,width] x [0,height].
         */
        fun fromQuadToRectangle(
            source: ImageQuad,
            width: Int,
            height: Int
        ): ProjectiveTransform {
            require(width >= 2 && height >= 2) { "Destination dimensions must be at least 2x2." }
            val points = source.pointsClockwise()
            require(isConvex(points)) { "Selected corners must form a convex quadrilateral in clockwise order." }

            val destination = listOf(
                Point2D(0.0, 0.0),
                Point2D(width.toDouble(), 0.0),
                Point2D(width.toDouble(), height.toDouble()),
                Point2D(0.0, height.toDouble())
            )
            val equations = Array(8) { DoubleArray(9) }
            for (index in 0 until 4) {
                val x = points[index].x
                val y = points[index].y
                val u = destination[index].x
                val v = destination[index].y
                equations[index * 2] = doubleArrayOf(
                    x, y, 1.0, 0.0, 0.0, 0.0, -u * x, -u * y, u
                )
                equations[index * 2 + 1] = doubleArrayOf(
                    0.0, 0.0, 0.0, x, y, 1.0, -v * x, -v * y, v
                )
            }
            val solution = solve(equations)
            return ProjectiveTransform(
                solution[0], solution[1], solution[2],
                solution[3], solution[4], solution[5],
                solution[6], solution[7]
            )
        }

        private fun isConvex(points: List<Point2D>): Boolean {
            var sign = 0
            var twiceArea = 0.0
            for (i in points.indices) {
                val p = points[i]
                val q = points[(i + 1) % 4]
                val r = points[(i + 2) % 4]
                val cross = (q.x - p.x) * (r.y - q.y) - (q.y - p.y) * (r.x - q.x)
                if (abs(cross) < SINGULAR_EPSILON) return false
                val currentSign = if (cross > 0.0) 1 else -1
                if (sign != 0 && currentSign != sign) return false
                sign = currentSign
                twiceArea += p.x * q.y - q.x * p.y
            }
            return abs(twiceArea) > SINGULAR_EPSILON
        }

        private fun solve(matrix: Array<DoubleArray>): DoubleArray {
            val size = 8
            for (column in 0 until size) {
                var pivot = column
                for (row in column + 1 until size) {
                    if (abs(matrix[row][column]) > abs(matrix[pivot][column])) pivot = row
                }
                require(abs(matrix[pivot][column]) > SINGULAR_EPSILON) {
                    "Selected quadrilateral produces a singular perspective transform."
                }
                val temp = matrix[column]
                matrix[column] = matrix[pivot]
                matrix[pivot] = temp

                val divisor = matrix[column][column]
                for (j in column until size + 1) matrix[column][j] /= divisor

                for (row in 0 until size) {
                    if (row == column) continue
                    val factor = matrix[row][column]
                    for (j in column until size + 1) {
                        matrix[row][j] -= factor * matrix[column][j]
                    }
                }
            }
            return DoubleArray(size) { matrix[it][size] }
        }
    }
}
