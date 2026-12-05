package com.coronaryai.imaging

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SequenceFrameSamplerTest {
    private fun frame(
        index: Long,
        score: Int,
        usable: Boolean = true,
        view: String = "TEST"
    ) = FrameQualityResult(
        provenance = FrameProvenance(
            "sequence-a", index, index * 100L, "TEST", 640, 480, 0, view
        ),
        meanLuminance = 0.5,
        luminanceStdDev = 0.1,
        laplacianVariance = 0.01,
        clippedPixelFraction = 0.0,
        interframeMeanDifference = null,
        qualityScore = score,
        issues = if (usable) emptySet() else setOf(FrameQualityIssue.POSSIBLE_BLUR)
    )

    @Test fun selectsBestFrameWithinTemporalBucketsAndPreservesOrder() {
        val input = listOf(
            frame(0, 40), frame(1, 90), frame(2, 30),
            frame(3, 50), frame(4, 80), frame(5, 20),
            frame(6, 70), frame(7, 60)
        )
        val selected = SequenceFrameSampler.select(input, 3)
        assertEquals(3, selected.size)
        assertEquals(listOf(1L, 4L, 6L), selected.map { it.provenance.frameIndex })
    }

    @Test fun excludesFramesMarkedUnusable() {
        val selected = SequenceFrameSampler.select(
            listOf(frame(0, 99, usable = false), frame(1, 50), frame(2, 60)),
            5
        )
        assertEquals(listOf(1L, 2L), selected.map { it.provenance.frameIndex })
        assertTrue(selected.all { it.usableForReview })
    }

    @Test fun keepsAllEligibleFramesWhenUnderLimit() {
        val selected = SequenceFrameSampler.select(listOf(frame(0, 20), frame(1, 30)), 5)
        assertEquals(2, selected.size)
    }

    @Test fun reservesRepresentationForEachViewWhenBudgetAllows() {
        val input = listOf(
            frame(0, 90, view = "LAO"),
            frame(1, 70, view = "LAO"),
            frame(2, 80, view = "RAO"),
            frame(3, 60, view = "RAO")
        )
        val selected = SequenceFrameSampler.select(input, 2)
        assertEquals(setOf("LAO", "RAO"), selected.map {
            it.provenance.viewIdentifier
        }.toSet())
        assertEquals(2, selected.size)
    }

    @Test fun choosesHighestQualityWhenOnlyOneFrameRequested() {
        val selected = SequenceFrameSampler.select(
            listOf(frame(0, 20), frame(1, 80), frame(2, 40)), 1
        )
        assertEquals(listOf(1L), selected.map { it.provenance.frameIndex })
    }
}
