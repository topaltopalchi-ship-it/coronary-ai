package com.coronaryai.imaging

import org.junit.Assert.*
import org.junit.Test

class BinaryMaskSkeletonizerTest {
    private fun mask(width: Int, height: Int, foreground: Set<Pair<Int, Int>>): SpatialSegmentationMask {
        val classes = IntArray(width * height)
        foreground.forEach { (x, y) -> classes[y * width + x] = 1 }
        return SpatialSegmentationMask(width, height, 2, classes, FrameProvenance(
            sourceId = "synthetic-mask",
            frameIndex = 0,
            timestampMillis = 0,
            sourceKind = "TEST",
            originalWidth = width,
            originalHeight = height,
            rotationDegrees = 0
        ))
    }

    @Test fun thinsHorizontalVesselLikeRegionToSinglePixelWideSkeleton() {
        val foreground = buildSet {
            for (y in 8..14) for (x in 4..27) add(x to y)
        }
        val result = BinaryMaskSkeletonizer.extract(mask(32, 24, foreground), 1)
        assertTrue(result is SkeletonizationResult.Extracted)
        val graph = (result as SkeletonizationResult.Extracted).graph
        assertTrue(graph.skeletonPixels.isNotEmpty())
        assertTrue(graph.skeletonPixels.all { it.y in 9..13 })
        assertTrue(graph.endpointCount >= 1)
        assertTrue(graph.researchOnly)
    }

    @Test fun preservesConnectedBranchJunctionAsGraphBranchPoint() {
        val foreground = buildSet {
            for (y in 3..17) for (x in 13..17) add(x to y)
            for (step in 0..10) for (offset in -2..2) {
                add((15 - step + offset) to (7 + step))
                add((15 + step + offset) to (7 + step))
            }
        }.filter { it.first in 0..31 && it.second in 0..23 }.toSet()
        val result = BinaryMaskSkeletonizer.extract(mask(32, 24, foreground), 1)
        assertTrue(result is SkeletonizationResult.Extracted)
        assertTrue((result as SkeletonizationResult.Extracted).graph.branchPointCount > 0)
    }


    @Test fun orderedPathIsReturnedForSimpleVesselLikeMask() {
        val foreground = buildSet {
            for (y in 8..14) for (x in 4..27) add(x to y)
        }
        val result = BinaryMaskSkeletonizer.extract(mask(32, 24, foreground), 1)
        assertTrue(result is SkeletonizationResult.Extracted)
        val path = (result as SkeletonizationResult.Extracted).graph.orderedSimplePathOrNull()
        assertNotNull(path)
        assertEquals(path!!.size, path.distinctBy { it.x to it.y }.size)
        assertTrue(path.size >= 2)
    }

    @Test fun simpleCenterlineLengthIsReportedOnlyInPixelUnits() {
        val foreground = buildSet {
            for (y in 8..14) for (x in 4..27) add(x to y)
        }
        val result = BinaryMaskSkeletonizer.extract(mask(32, 24, foreground), 1)
        assertTrue(result is SkeletonizationResult.Extracted)
        val graph = (result as SkeletonizationResult.Extracted).graph
        val measurement = graph.simplePathMeasurementOrNull()
        assertNotNull(measurement)
        assertTrue(measurement!!.pixelLength > 0.0)
        assertTrue(measurement.pixelCount >= 2)
        assertTrue(measurement.researchOnly)
        assertTrue(kotlin.math.abs(measurement.start.x - measurement.end.x) >= 20)
    }

    @Test fun branchedSkeletonDoesNotProduceSingleOrderedPath() {
        val foreground = buildSet {
            for (y in 3..17) for (x in 13..17) add(x to y)
            for (step in 0..10) for (offset in -2..2) {
                add((15 - step + offset) to (7 + step))
                add((15 + step + offset) to (7 + step))
            }
        }.filter { it.first in 0..31 && it.second in 0..23 }.toSet()
        val result = BinaryMaskSkeletonizer.extract(mask(32, 24, foreground), 1)
        assertTrue(result is SkeletonizationResult.Extracted)
        assertNull((result as SkeletonizationResult.Extracted).graph.orderedSimplePathOrNull())
    }

    @Test fun branchedCenterlineDoesNotProduceSinglePathLength() {
        val foreground = buildSet {
            for (y in 3..17) for (x in 13..17) add(x to y)
            for (step in 0..10) for (offset in -2..2) {
                add((15 - step + offset) to (7 + step))
                add((15 + step + offset) to (7 + step))
            }
        }.filter { it.first in 0..31 && it.second in 0..23 }.toSet()
        val result = BinaryMaskSkeletonizer.extract(mask(32, 24, foreground), 1)
        assertTrue(result is SkeletonizationResult.Extracted)
        assertNull((result as SkeletonizationResult.Extracted).graph.simplePathMeasurementOrNull())
    }

    @Test fun rejectsMissingOrTooSmallTargetClass() {
        val result = BinaryMaskSkeletonizer.extract(mask(16, 16, setOf(2 to 2, 3 to 2)), 1)
        assertTrue(result is SkeletonizationResult.Rejected)
    }


    @Test fun rejectsDisconnectedForegroundComponents() {
        val foreground = buildSet {
            for (y in 3..4) for (x in 3..4) add(x to y)
            for (y in 18..19) for (x in 20..21) add(x to y)
        }
        val result = BinaryMaskSkeletonizer.extract(mask(32, 24, foreground), 1)
        assertTrue(result is SkeletonizationResult.Rejected)
        assertTrue((result as SkeletonizationResult.Rejected).reason.contains("disconnected"))
    }

    @Test fun rejectsUnknownClassIndex() {
        val result = BinaryMaskSkeletonizer.extract(mask(16, 16, (2..8).flatMap { x ->
            (2..8).map { y -> x to y }
        }.toSet()), 2)
        assertTrue(result is SkeletonizationResult.Rejected)
    }
}
