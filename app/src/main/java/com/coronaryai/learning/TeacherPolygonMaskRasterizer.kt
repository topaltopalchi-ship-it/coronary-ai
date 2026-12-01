package com.coronaryai.learning

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Converts clinician-reviewed normalized polygons into a single-channel mask.
 * Pixel values are fixed by the training contract: 0 background, 1 vessel
 * lumen, 2 lesion-region proposal. This is geometry conversion only.
 */
object TeacherPolygonMaskRasterizer {
    private const val MAX_PIXELS = 16_777_216L
    private const val EPSILON = 1e-9

    sealed class Result {
        data class Success(val width: Int, val height: Int, val pixels: ByteArray) : Result()
        data class Rejected(val reason: String) : Result()
    }

    private data class Point(val x: Double, val y: Double)

    fun rasterize(width: Int, height: Int, regions: List<TeacherRegion>): Result {
        if (width <= 0 || height <= 0 || width.toLong() * height.toLong() > MAX_PIXELS) {
            return Result.Rejected("invalid_or_oversized_mask_dimensions")
        }
        if (regions.isEmpty()) return Result.Rejected("empty_regions")

        val mask = ByteArray(width * height)
        for ((regionIndex, region) in regions.withIndex()) {
            if (region.geometry != TeacherRegionGeometry.POLYGON) {
                return Result.Rejected("region_${regionIndex}_must_be_polygon")
            }
            val label = when (region.label) {
                "VESSEL_LUMEN" -> 1
                "LESION_REGION" -> 2
                else -> return Result.Rejected("region_${regionIndex}_unknown_segmentation_label")
            }
            if (region.points.any { !it.isInsideFrame() }) {
                return Result.Rejected("region_${regionIndex}_coordinate_out_of_bounds")
            }

            val points = region.points.map { Point(it.x * width, it.y * height) }
                .let { input ->
                    if (input.size > 1 && samePoint(input.first(), input.last())) input.dropLast(1) else input
                }
            if (points.size < 3 || points.distinctBy { Pair(it.x, it.y) }.size < 3) {
                return Result.Rejected("region_${regionIndex}_insufficient_distinct_points")
            }
            if (abs(signedArea(points)) <= EPSILON) {
                return Result.Rejected("region_${regionIndex}_zero_area")
            }
            if (hasSelfIntersection(points)) {
                return Result.Rejected("region_${regionIndex}_self_intersection")
            }

            val minX = max(0, floor(points.minOf { it.x }).toInt())
            val maxX = min(width - 1, ceil(points.maxOf { it.x }).toInt() - 1)
            val minY = max(0, floor(points.minOf { it.y }).toInt())
            val maxY = min(height - 1, ceil(points.maxOf { it.y }).toInt() - 1)
            if (minX > maxX || minY > maxY) {
                return Result.Rejected("region_${regionIndex}_outside_raster")
            }

            for (y in minY..maxY) {
                for (x in minX..maxX) {
                    if (!contains(points, x + 0.5, y + 0.5)) continue
                    val index = y * width + x
                    val existing = mask[index].toInt()
                    if (existing != 0 && existing != label) {
                        return Result.Rejected("cross_class_polygon_overlap")
                    }
                    mask[index] = label.toByte()
                }
            }
        }
        return Result.Success(width, height, mask)
    }

    private fun samePoint(a: Point, b: Point): Boolean =
        abs(a.x - b.x) <= EPSILON && abs(a.y - b.y) <= EPSILON

    private fun signedArea(points: List<Point>): Double {
        var area = 0.0
        points.indices.forEach { index ->
            val current = points[index]
            val next = points[(index + 1) % points.size]
            area += current.x * next.y - next.x * current.y
        }
        return area / 2.0
    }

    private fun contains(points: List<Point>, x: Double, y: Double): Boolean {
        var inside = false
        for (index in points.indices) {
            val a = points[index]
            val b = points[(index + 1) % points.size]
            if (onSegment(a, b, Point(x, y))) return true
            val crosses = (a.y > y) != (b.y > y)
            if (crosses) {
                val intersectionX = (b.x - a.x) * (y - a.y) / (b.y - a.y) + a.x
                if (x < intersectionX) inside = !inside
            }
        }
        return inside
    }

    private fun onSegment(a: Point, b: Point, p: Point): Boolean {
        val cross = (p.x - a.x) * (b.y - a.y) - (p.y - a.y) * (b.x - a.x)
        if (abs(cross) > EPSILON) return false
        return p.x >= min(a.x, b.x) - EPSILON &&
            p.x <= max(a.x, b.x) + EPSILON &&
            p.y >= min(a.y, b.y) - EPSILON &&
            p.y <= max(a.y, b.y) + EPSILON
    }

    private fun hasSelfIntersection(points: List<Point>): Boolean {
        val count = points.size
        for (i in 0 until count) {
            val a1 = points[i]
            val a2 = points[(i + 1) % count]
            for (j in i + 1 until count) {
                if (j == i || j == (i + 1) % count || (j + 1) % count == i) continue
                val b1 = points[j]
                val b2 = points[(j + 1) % count]
                if (segmentsIntersect(a1, a2, b1, b2)) return true
            }
        }
        return false
    }

    private fun segmentsIntersect(a: Point, b: Point, c: Point, d: Point): Boolean {
        fun orientation(p: Point, q: Point, r: Point): Double =
            (q.x - p.x) * (r.y - p.y) - (q.y - p.y) * (r.x - p.x)

        val o1 = orientation(a, b, c)
        val o2 = orientation(a, b, d)
        val o3 = orientation(c, d, a)
        val o4 = orientation(c, d, b)
        if (((o1 > EPSILON && o2 < -EPSILON) || (o1 < -EPSILON && o2 > EPSILON)) &&
            ((o3 > EPSILON && o4 < -EPSILON) || (o3 < -EPSILON && o4 > EPSILON))
        ) return true
        return (abs(o1) <= EPSILON && onSegment(a, b, c)) ||
            (abs(o2) <= EPSILON && onSegment(a, b, d)) ||
            (abs(o3) <= EPSILON && onSegment(c, d, a)) ||
            (abs(o4) <= EPSILON && onSegment(c, d, b))
    }
}
