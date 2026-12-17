package com.coronaryai

import java.util.ArrayDeque
import kotlin.math.roundToInt

/**
 * Conservative centerline extraction for a single, seeded vessel component.
 *
 * The component is thinned with Zhang-Suen. Only a single unbranched path
 * with exactly two endpoints is accepted. Bifurcations, loops, and ambiguous
 * skeletons are rejected rather than silently selecting a potentially wrong
 * branch. This is a research geometry primitive, not a validated coronary
 * tree-tracking algorithm.
 */
object VesselCenterlineExtractor {
    enum class Failure {
        INVALID_SEED,
        COMPONENT_TOO_SMALL,
        EMPTY_SKELETON,
        BRANCHED_OR_LOOPED,
        INCOMPLETE_PATH
    }

    sealed class Result {
        data class Success(val points: List<LesionProfileAnalyzer.PixelPoint>) : Result()
        data class Rejected(val reason: Failure) : Result()
    }

    fun extract(
        probabilities: FloatArray,
        height: Int,
        width: Int,
        seedX: Float,
        seedY: Float,
        threshold: Float = 0.5f,
        minimumComponentPixels: Int = 20,
        maximumIterations: Int = 1024
    ): Result {
        require(height > 0 && width > 0) { "Image dimensions must be positive." }
        require(probabilities.size == height * width) {
            "Probability map size does not match its dimensions."
        }
        require(probabilities.all { it.isFinite() && it in 0f..1f }) {
            "Probability map contains invalid values."
        }
        require(threshold in 0.01f..0.99f) { "Threshold must be between 0.01 and 0.99." }
        require(minimumComponentPixels >= 2 && maximumIterations > 0) {
            "Component size and iteration limit must be positive."
        }

        if (!seedX.isFinite() || !seedY.isFinite()) {
            return Result.Rejected(Failure.INVALID_SEED)
        }
        val sx = seedX.roundToInt()
        val sy = seedY.roundToInt()
        if (sx !in 0 until width || sy !in 0 until height ||
            probabilities[sy * width + sx] < threshold
        ) {
            return Result.Rejected(Failure.INVALID_SEED)
        }

        val component = extractComponent(probabilities, height, width, sx, sy, threshold)
        if (component.count { it } < minimumComponentPixels) {
            return Result.Rejected(Failure.COMPONENT_TOO_SMALL)
        }

        val skeleton = thin(component, height, width, maximumIterations)
        val skeletonIndices = skeleton.indices.filter { skeleton[it] }
        if (skeletonIndices.size < 2) return Result.Rejected(Failure.EMPTY_SKELETON)

        val endpoints = mutableListOf<Int>()
        for (index in skeletonIndices) {
            val degree = neighbors(index, skeleton, height, width).size
            if (degree == 1) endpoints += index
            else if (degree > 2) return Result.Rejected(Failure.BRANCHED_OR_LOOPED)
        }
        if (endpoints.size != 2) return Result.Rejected(Failure.BRANCHED_OR_LOOPED)

        val ordered = mutableListOf<Int>()
        val visited = HashSet<Int>()
        var previous = -1
        var current = endpoints[0]
        while (true) {
            if (!visited.add(current)) return Result.Rejected(Failure.INCOMPLETE_PATH)
            ordered += current
            if (current == endpoints[1]) break
            val candidates = neighbors(current, skeleton, height, width)
                .filter { it != previous && it !in visited }
            if (candidates.size != 1) return Result.Rejected(Failure.INCOMPLETE_PATH)
            previous = current
            current = candidates.single()
        }
        if (ordered.size != skeletonIndices.size) {
            return Result.Rejected(Failure.INCOMPLETE_PATH)
        }

        return Result.Success(ordered.map { index ->
            LesionProfileAnalyzer.PixelPoint(
                x = (index % width).toFloat(),
                y = (index / width).toFloat()
            )
        })
    }

    private fun extractComponent(
        probabilities: FloatArray,
        height: Int,
        width: Int,
        seedX: Int,
        seedY: Int,
        threshold: Float
    ): BooleanArray {
        val mask = BooleanArray(width * height)
        val queue = ArrayDeque<Int>()
        val seed = seedY * width + seedX
        mask[seed] = true
        queue.add(seed)
        while (queue.isNotEmpty()) {
            val index = queue.removeFirst()
            val x = index % width
            val y = index / width
            for (dy in -1..1) for (dx in -1..1) {
                if (dx == 0 && dy == 0) continue
                val nx = x + dx
                val ny = y + dy
                if (nx !in 0 until width || ny !in 0 until height) continue
                val next = ny * width + nx
                if (!mask[next] && probabilities[next] >= threshold) {
                    mask[next] = true
                    queue.add(next)
                }
            }
        }
        return mask
    }

    private fun thin(
        source: BooleanArray,
        height: Int,
        width: Int,
        maximumIterations: Int
    ): BooleanArray {
        val image = source.copyOf()
        for (iteration in 0 until maximumIterations) {
            var changed = false
            for (step in 0..1) {
                val remove = mutableListOf<Int>()
                for (y in 1 until height - 1) {
                    for (x in 1 until width - 1) {
                        val index = y * width + x
                        if (!image[index]) continue
                        val p = booleanArrayOf(
                            image[(y - 1) * width + x],       // N
                            image[(y - 1) * width + x + 1],   // NE
                            image[y * width + x + 1],         // E
                            image[(y + 1) * width + x + 1],   // SE
                            image[(y + 1) * width + x],       // S
                            image[(y + 1) * width + x - 1],   // SW
                            image[y * width + x - 1],         // W
                            image[(y - 1) * width + x - 1]    // NW
                        )
                        val count = p.count { it }
                        if (count !in 2..6) continue
                        var transitions = 0
                        for (i in p.indices) {
                            if (!p[i] && p[(i + 1) % 8]) transitions++
                        }
                        if (transitions != 1) continue

                        val north = p[0]
                        val east = p[2]
                        val south = p[4]
                        val west = p[6]
                        val condition = if (step == 0) {
                            !(north && east && south) && !(east && south && west)
                        } else {
                            !(north && east && west) && !(north && south && west)
                        }
                        if (condition) remove += index
                    }
                }
                if (remove.isNotEmpty()) {
                    remove.forEach { image[it] = false }
                    changed = true
                }
            }
            if (!changed) return image
        }
        // Hitting the iteration cap is treated as a non-converged mask.
        return BooleanArray(image.size)
    }

    private fun neighbors(
        index: Int,
        skeleton: BooleanArray,
        height: Int,
        width: Int
    ): List<Int> {
        val x = index % width
        val y = index / width
        val result = ArrayList<Int>(8)
        for (dy in -1..1) for (dx in -1..1) {
            if (dx == 0 && dy == 0) continue
            val nx = x + dx
            val ny = y + dy
            if (nx in 0 until width && ny in 0 until height) {
                val candidate = ny * width + nx
                if (skeleton[candidate]) result += candidate
            }
        }
        return result
    }
}
