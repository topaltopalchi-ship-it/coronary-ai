package com.coronaryai.imaging

import org.junit.Assert.*
import org.junit.Test

class CenterlineNarrowingCandidateDetectorTest {
    private val calibration = MetricCalibration(
        calibrationId = "narrowing-cal",
        sourceFrameId = "narrowing-frame",
        imageWidth = 40,
        imageHeight = 32,
        millimetersPerPixelX = 0.1,
        millimetersPerPixelY = 0.1,
        method = MetricCalibrationMethod.SAME_PLANE_REFERENCE_OBJECT,
        review = MetricCalibrationReview.APPROVED,
        evidenceReference = "synthetic-calibration-evidence",
        reviewerReference = "test-reviewer",
        vesselPlaneMatchConfirmed = true,
        localRegionDescription = "synthetic test image",
        uncertaintyPercent = 1.0
    )

    private fun samples(): List<MaskCrossSectionSample> =
        (0 until 18).map { index ->
            val halfWidthPixels = if (index in 8..9) 2.0 else 4.0
            MaskCrossSectionSample(
                centerlineIndex = index,
                edgePair = VesselEdgePair(
                    firstXPixel = 5.0 + index,
                    firstYPixel = 16.0 - halfWidthPixels,
                    secondXPixel = 5.0 + index,
                    secondYPixel = 16.0 + halfWidthPixels,
                    centerlineIndex = index
                )
            )
        }

    @Test fun proposesContiguousLocalWidthReductionAsResearchCandidate() {
        val result = CenterlineNarrowingCandidateDetector.detect(
            samples = samples(),
            calibration = calibration,
            config = CenterlineNarrowingCandidateDetector.Config(
                referenceWindowPoints = 2,
                referenceGapPoints = 2,
                maximumCandidateToReferenceRatio = 0.75,
                minimumConsecutiveCandidatePoints = 2
            )
        )
        assertTrue(result is NarrowingCandidateDetectionResult.Candidates)
        val candidates = (result as NarrowingCandidateDetectionResult.Candidates).items
        assertEquals(1, candidates.size)
        assertEquals(8, candidates.single().startCenterlineIndex)
        assertEquals(9, candidates.single().endCenterlineIndex)
        assertEquals(0.4, candidates.single().minimumLumenWidthMillimeters, 1e-6)
        assertEquals(0.8, candidates.single().localReferenceWidthMillimeters, 1e-6)
        assertEquals(0.5, candidates.single().minimumWidthRatio, 1e-6)
        assertTrue(candidates.single().researchOnly)
    }

    @Test fun rejectsUnapprovedCalibration() {
        val result = CenterlineNarrowingCandidateDetector.detect(
            samples(),
            calibration.copy(review = MetricCalibrationReview.PENDING)
        )
        assertTrue(result is NarrowingCandidateDetectionResult.Rejected)
    }

    @Test fun rejectsNonContiguousCenterlineIndices() {
        val broken = samples().filterNot { it.centerlineIndex == 6 }
        val result = CenterlineNarrowingCandidateDetector.detect(broken, calibration)
        assertTrue(result is NarrowingCandidateDetectionResult.Rejected)
    }

    @Test fun rejectsMismatchedEdgePairIndex() {
        val broken = samples().toMutableList()
        val sample = broken[4]
        broken[4] = sample.copy(edgePair = sample.edgePair.copy(centerlineIndex = 99))
        val result = CenterlineNarrowingCandidateDetector.detect(broken, calibration)
        assertTrue(result is NarrowingCandidateDetectionResult.Rejected)
    }

    @Test fun returnsNoCandidatesForUniformSyntheticVessel() {
        val uniform = samples().map { sample ->
            sample.copy(
                edgePair = sample.edgePair.copy(
                    firstYPixel = 12.0,
                    secondYPixel = 20.0
                )
            )
        }
        val result = CenterlineNarrowingCandidateDetector.detect(
            uniform,
            calibration,
            CenterlineNarrowingCandidateDetector.Config(
                referenceWindowPoints = 2,
                referenceGapPoints = 2,
                minimumConsecutiveCandidatePoints = 2
            )
        )
        assertTrue(result is NarrowingCandidateDetectionResult.Candidates)
        assertTrue((result as NarrowingCandidateDetectionResult.Candidates).items.isEmpty())
    }

    @Test fun maskEntryPointRejectsUnapprovedCalibration() {
        val classes = IntArray(40 * 32)
        for (y in 12..18) for (x in 4..35) classes[y * 40 + x] = 1
        val mask = SpatialSegmentationMask(
            width = 40,
            height = 32,
            classCount = 2,
            classIndexByPixel = classes,
            provenance = FrameProvenance(
                sourceId = "narrowing-frame",
                frameIndex = 0,
                timestampMillis = 0,
                sourceKind = "TEST",
                originalWidth = 40,
                originalHeight = 32,
                rotationDegrees = 0
            )
        )
        val skeleton = BinaryMaskSkeletonizer.extract(mask, 1) as SkeletonizationResult.Extracted
        val result = CenterlineNarrowingCandidateDetector.detectFromMask(
            mask,
            skeleton.graph,
            calibration.copy(review = MetricCalibrationReview.PENDING)
        )
        assertTrue(result is NarrowingCandidateDetectionResult.Rejected)
    }

}
