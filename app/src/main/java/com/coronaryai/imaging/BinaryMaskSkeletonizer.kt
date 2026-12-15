package com.coronaryai.imaging

/**
 * Research-only binary-mask skeletonization using the two-phase Zhang-Suen thinning rule.
 *
 * The caller must supply a model-specific class index. This component does not decide
 * which segmentation class represents a coronary artery and does not infer a diagnosis.
 * It returns a pixel-coordinate graph; metric conversion requires a separate approved
 * calibration and anatomical review.
 */
data class SkeletonPixel(val x: Int, val y: Int, val neighborCount: Int)

/** Pixel-grid path measurement only; it is not a physical length in millimetres. */
data class SkeletonPixelPathMeasurement(
    val start: SkeletonPixel,
    val end: SkeletonPixel,
    val pixelLength: Double,
    val pixelCount: Int,
    val researchOnly: Boolean = true
) {
    init {
        require(pixelLength.isFinite() && pixelLength >= 0.0)
        require(pixelCount >= 2)
        require(researchOnly)
    }
}

data class BinarySkeletonGraph(
    val width: Int,
    val height: Int,
    val classIndex: Int,
    val skeletonPixels: List<SkeletonPixel>,
    val iterationCount: Int,
    val researchOnly: Boolean = true
) {
    init {
        require(width > 0 && height > 0 && classIndex >= 0)
        require(skeletonPixels.isNotEmpty())
        require(iterationCount >= 0)
        require(researchOnly)
    }

    val endpointCount: Int get() = skeletonPixels.count { it.neighborCount == 1 }
    val branchPointCount: Int get() = skeletonPixels.count { it.neighborCount >= 3 }

    /**
     * Measures a simple unbranched centerline in pixel units.
     * Branched/cyclic/disconnected graphs return null. No mm conversion is performed.
     */
    fun simplePathMeasurementOrNull(): SkeletonPixelPathMeasurement? {
        val path = orderedSimplePathOrNull() ?: return null
        if (path.size < 2) return null
        var length = 0.0
        for (index in 1 until path.size) {
            val dx = (path[index].x - path[index - 1].x).toDouble()
            val dy = (path[index].y - path[index - 1].y).toDouble()
            length += kotlin.math.sqrt(dx * dx + dy * dy)
        }
        if (!length.isFinite()) return null
        return SkeletonPixelPathMeasurement(
            start = path.first(),
            end = path.last(),
            pixelLength = length,
            pixelCount = path.size
        )
    }

    /**
     * Returns an ordered path only for a simple, unbranched skeleton.
     * Branched, cyclic, or topologically ambiguous graphs are rejected.
     */
    fun orderedSimplePathOrNull(): List<SkeletonPixel>? {
        // Build an explicitly undirected graph. Packed coordinate keys avoid relying on
        // Pair/infix-expression parsing and ensure every accepted edge is reciprocal.
        fun key(x: Int, y: Int): Long =
            (x.toLong() shl 32) xor (y.toLong() and 0xffffffffL)

        val pixelsByKey = HashMap<Long, SkeletonPixel>(skeletonPixels.size)
        for (pixel in skeletonPixels) {
            if (pixelsByKey.put(key(pixel.x, pixel.y), pixel) != null) return null
        }
        val adjacency = HashMap<Long, MutableSet<Long>>(skeletonPixels.size)
        pixelsByKey.keys.forEach { adjacency[it] = LinkedHashSet() }

        for (pixel in skeletonPixels) {
            val source = key(pixel.x, pixel.y)
            for (dy in -1..1) for (dx in -1..1) {
                if (dx == 0 && dy == 0) continue
                val target = key(pixel.x + dx, pixel.y + dy)
                if (target !in pixelsByKey || source >= target) continue
                // Do not create a diagonal shortcut when either orthogonal bridge exists.
                if (dx != 0 && dy != 0 &&
                    (key(pixel.x + dx, pixel.y) in pixelsByKey ||
                        key(pixel.x, pixel.y + dy) in pixelsByKey)
                ) continue
                adjacency.getValue(source).add(target)
                adjacency.getValue(target).add(source)
            }
        }

        val endpoints = adjacency.filterValues { it.size == 1 }.keys
        if (endpoints.size != 2 || adjacency.values.any { it.isEmpty() || it.size > 2 }) return null
        val start = endpoints.first()
        val ordered = ArrayList<SkeletonPixel>(skeletonPixels.size)
        val visited = HashSet<Long>(skeletonPixels.size)
        var previous: Long? = null
        var current = start

        while (true) {
            if (!visited.add(current)) return null
            ordered += pixelsByKey[current] ?: return null
            val next = adjacency.getValue(current).filter { it != previous && it !in visited }
            if (next.isEmpty()) break
            if (next.size != 1) return null
            previous = current
            current = next.single()
        }
        return ordered.takeIf { it.size == skeletonPixels.size && current in endpoints }
    }
}

sealed class SkeletonizationResult {
    data class Extracted(val graph: BinarySkeletonGraph) : SkeletonizationResult()
    data class Rejected(val reason: String) : SkeletonizationResult()
}

object BinaryMaskSkeletonizer {
    const val MAX_MASK_PIXELS = 1_048_576
    private const val MAX_ITERATIONS = 4096

    fun extract(
        mask: SpatialSegmentationMask,
        targetClassIndex: Int,
        minimumForegroundPixels: Int = 8
    ): SkeletonizationResult {
        if (targetClassIndex !in 0 until mask.classCount) {
            return SkeletonizationResult.Rejected("Target class is outside the mask class range")
        }
        val pixelCount = mask.width.toLong() * mask.height.toLong()
        if (pixelCount > MAX_MASK_PIXELS || pixelCount > Int.MAX_VALUE) {
            return SkeletonizationResult.Rejected("Mask exceeds the configured pixel limit")
        }
        if (minimumForegroundPixels < 1) {
            return SkeletonizationResult.Rejected("Minimum foreground area must be positive")
        }

        val binary = BooleanArray(pixelCount.toInt()) { index ->
            mask.classIndexByPixel[index] == targetClassIndex
        }
        val foregroundCount = binary.count { it }
        if (foregroundCount < minimumForegroundPixels) {
            return SkeletonizationResult.Rejected("Target class has insufficient foreground pixels")
        }
        if (!isSingleEightConnectedComponent(binary, mask.width, mask.height)) {
            return SkeletonizationResult.Rejected("Target class contains disconnected foreground components")
        }

        var iterations = 0
        var changed: Boolean
        do {
            changed = false
            if (iterations >= MAX_ITERATIONS) {
                return SkeletonizationResult.Rejected("Skeletonization did not converge within its safety limit")
            }
            if (thinSubIteration(binary, mask.width, mask.height, firstPhase = true)) changed = true
            if (thinSubIteration(binary, mask.width, mask.height, firstPhase = false)) changed = true
            iterations++
        } while (changed)

        val pixels = ArrayList<SkeletonPixel>()
        for (y in 0 until mask.height) {
            for (x in 0 until mask.width) {
                val index = y * mask.width + x
                if (!binary[index]) continue
                pixels += SkeletonPixel(x, y, neighborCount(binary, mask.width, mask.height, x, y))
            }
        }
        if (pixels.isEmpty()) {
            return SkeletonizationResult.Rejected("Thinning produced an empty skeleton")
        }

        return SkeletonizationResult.Extracted(
            BinarySkeletonGraph(mask.width, mask.height, targetClassIndex, pixels, iterations)
        )
    }

    /**
     * A single connected foreground component is required before thinning.
     * Eight-connectivity is used so diagonal pixel contacts are not discarded.
     */
    private fun isSingleEightConnectedComponent(
        image: BooleanArray,
        width: Int,
        height: Int
    ): Boolean {
        val first = image.indexOfFirst { it }
        if (first < 0) return false
        val visited = BooleanArray(image.size)
        val queue = IntArray(image.size)
        var head = 0
        var tail = 0
        queue[tail++] = first
        visited[first] = true
        while (head < tail) {
            val current = queue[head++]
            val x = current % width
            val y = current / width
            for (dy in -1..1) for (dx in -1..1) {
                if (dx == 0 && dy == 0) continue
                val nx = x + dx
                val ny = y + dy
                if (nx !in 0 until width || ny !in 0 until height) continue
                val next = ny * width + nx
                if (image[next] && !visited[next]) {
                    visited[next] = true
                    queue[tail++] = next
                }
            }
        }
        return tail == image.count { it }
    }

    private fun thinSubIteration(
        image: BooleanArray,
        width: Int,
        height: Int,
        firstPhase: Boolean
    ): Boolean {
        val remove = ArrayList<Int>()
        for (y in 1 until height - 1) {
            for (x in 1 until width - 1) {
                val index = y * width + x
                if (!image[index]) continue

                // Clockwise neighborhood: P2 through P9.
                val p2 = image[(y - 1) * width + x]
                val p3 = image[(y - 1) * width + x + 1]
                val p4 = image[y * width + x + 1]
                val p5 = image[(y + 1) * width + x + 1]
                val p6 = image[(y + 1) * width + x]
                val p7 = image[(y + 1) * width + x - 1]
                val p8 = image[y * width + x - 1]
                val p9 = image[(y - 1) * width + x - 1]

                val neighbors = booleanArrayOf(p2, p3, p4, p5, p6, p7, p8, p9)
                val count = neighbors.count { it }
                if (count !in 2..6) continue

                var transitions = 0
                for (i in neighbors.indices) {
                    if (!neighbors[i] && neighbors[(i + 1) % neighbors.size]) transitions++
                }
                if (transitions != 1) continue

                val phaseCondition = if (firstPhase) {
                    !(p2 && p4 && p6) && !(p4 && p6 && p8)
                } else {
                    !(p2 && p4 && p8) && !(p2 && p6 && p8)
                }
                if (phaseCondition) remove += index
            }
        }
        remove.forEach { image[it] = false }
        return remove.isNotEmpty()
    }

    private fun neighborCount(
        image: BooleanArray,
        width: Int,
        height: Int,
        x: Int,
        y: Int
    ): Int {
        var count = 0
        for (dy in -1..1) for (dx in -1..1) {
            if (dx == 0 && dy == 0) continue
            val nx = x + dx
            val ny = y + dy
            if (nx !in 0 until width || ny !in 0 until height || !image[ny * width + nx]) continue
            if (dx != 0 && dy != 0) {
                val horizontalBridge = image[y * width + nx]
                val verticalBridge = image[ny * width + x]
                if (horizontalBridge || verticalBridge) continue
            }
            count++
        }
        return count
    }
}
