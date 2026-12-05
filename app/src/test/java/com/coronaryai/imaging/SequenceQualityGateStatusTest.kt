package com.coronaryai.imaging

import org.junit.Assert.assertEquals
import org.junit.Test

class SequenceQualityGateStatusTest {
    private fun assessment(index: Long, issues: Set<FrameQualityIssue>) = FrameQualityResult(
        provenance = FrameProvenance("quality-gate", index, index * 100L, "TEST", 320, 240, 0),
        meanLuminance = 0.5,
        luminanceStdDev = 0.1,
        laplacianVariance = 0.01,
        clippedPixelFraction = 0.0,
        interframeMeanDifference = null,
        qualityScore = 80,
        issues = issues
    )

    private fun result(vararg assessments: FrameQualityResult) = SequenceAnalysisResult(
        qualityAssessments = assessments.toList(),
        analyzedFrames = emptyList(),
        temporalSummary = TemporalSequenceSummary(
            frameCount = assessments.size,
            excludedFrameCount = assessments.count { !it.usableForReview },
            viewCount = 1,
            meanAdjacentFrameDifference = null,
            perViewIntensity = emptyList()
        ),
        multiViewReadiness = MultiViewReadiness(
            status = MultiViewReadinessStatus.INSUFFICIENT_DISTINCT_VIEWS,
            distinctViewCount = 1,
            maximumAngularSeparationDegrees = null,
            minimumRequiredSeparationDegrees = 25.0
        )
    )

    @Test fun reportsAllFramesUsable() {
        assertEquals(
            SequenceQualityGateStatus.ALL_FRAMES_USABLE,
            result(assessment(0, emptySet())).qualityGateStatus
        )
    }

    @Test fun reportsPartialExclusionAndReasonCounts() {
        val output = result(
            assessment(0, emptySet()),
            assessment(1, setOf(FrameQualityIssue.POSSIBLE_BLUR)),
            assessment(2, setOf(FrameQualityIssue.TOO_DARK, FrameQualityIssue.LOW_CONTRAST))
        )
        assertEquals(SequenceQualityGateStatus.SOME_FRAMES_EXCLUDED, output.qualityGateStatus)
        assertEquals(1, output.exclusionCounts[FrameQualityIssue.POSSIBLE_BLUR])
        assertEquals(1, output.exclusionCounts[FrameQualityIssue.TOO_DARK])
        assertEquals(1, output.exclusionCounts[FrameQualityIssue.LOW_CONTRAST])
    }

    @Test fun reportsNoUsableFrames() {
        assertEquals(
            SequenceQualityGateStatus.NO_USABLE_FRAMES,
            result(
                assessment(0, setOf(FrameQualityIssue.TOO_DARK)),
                assessment(1, setOf(FrameQualityIssue.POSSIBLE_BLUR))
            ).qualityGateStatus
        )
    }

    @Test fun emptySequenceIsNotReportedAsUsable() {
        assertEquals(
            SequenceQualityGateStatus.NO_USABLE_FRAMES,
            result().qualityGateStatus
        )
    }
}
