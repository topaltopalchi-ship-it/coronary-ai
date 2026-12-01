package com.coronaryai.imaging

import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineCoronaryGeometryGateTest {
    private val provenance = FrameProvenance(
        sourceId = "gate-source",
        frameIndex = 7,
        timestampMillis = 700,
        sourceKind = "TEST",
        originalWidth = 40,
        originalHeight = 32,
        rotationDegrees = 0
    )

    private val calibration = MetricCalibration(
        calibrationId = "gate-calibration",
        sourceFrameId = OfflineCoronaryGeometryGate.sourceFrameIdentity(provenance),
        imageWidth = 40,
        imageHeight = 32,
        millimetersPerPixelX = 0.1,
        millimetersPerPixelY = 0.1,
        method = MetricCalibrationMethod.SAME_PLANE_REFERENCE_OBJECT,
        review = MetricCalibrationReview.APPROVED,
        evidenceReference = "synthetic-evidence",
        reviewerReference = "test-reviewer",
        vesselPlaneMatchConfirmed = true,
        localRegionDescription = "synthetic test only",
        uncertaintyPercent = 1.0
    )

    private fun analysis(
        frame: FrameProvenance = provenance,
        width: Int = 40,
        height: Int = 32
    ): OfflineSegmentationAnalysis {
        val classes = IntArray(width * height)
        for (x in 4 until width - 4) {
            val halfWidth = if (x in 18..19) 1 else 4
            for (y in (16 - halfWidth)..(16 + halfWidth)) {
                classes[y * width + x] = 1
            }
        }
        val mask = SpatialSegmentationMask(width, height, 2, classes, frame)
        val skeletonPixels = (4 until width - 4).map { x ->
            SkeletonPixel(x, 16, if (x == 4 || x == width - 5) 1 else 2)
        }
        val graph = BinarySkeletonGraph(width, height, 1, skeletonPixels, 1)
        val inference = LocalInferenceResult(
            status = LocalInferenceStatus.OUTPUT_AVAILABLE,
            modelId = "synthetic-model",
            modelVersion = "test",
            outputShape = listOf(1, height, width, 2),
            outputTensor = FloatArray(0),
            provenance = frame
        )
        return OfflineSegmentationAnalysis(
            inference = inference,
            segmentation = null,
            sourceFrameMask = mask,
            skeletonization = SkeletonizationResult.Extracted(graph)
        )
    }

    @Test fun rejectsCalibrationFromAnotherSourceFrame() {
        val result = OfflineCoronaryGeometryGate.detectNarrowingCandidates(
            analysis(),
            calibration.copy(sourceFrameId = "another-frame"),
            expectedLumenClassIndex = 1
        )
        assertTrue(result is NarrowingCandidateDetectionResult.Rejected)
    }

    @Test fun rejectsCalibrationDimensionsThatDifferFromSourceMask() {
        val result = OfflineCoronaryGeometryGate.detectNarrowingCandidates(
            analysis(width = 38),
            calibration,
            expectedLumenClassIndex = 1
        )
        assertTrue(result is NarrowingCandidateDetectionResult.Rejected)
    }

    @Test fun rejectsSkeletonForWrongSemanticClass() {
        val wrongGraph = BinarySkeletonGraph(
            40, 32, 0,
            (4 until 36).map { x ->
                SkeletonPixel(x, 16, if (x == 4 || x == 35) 1 else 2)
            },
            1
        )
        val base = analysis()
        val result = OfflineCoronaryGeometryGate.detectNarrowingCandidates(
            base.copy(skeletonization = SkeletonizationResult.Extracted(wrongGraph)),
            calibration,
            expectedLumenClassIndex = 1
        )
        assertTrue(result is NarrowingCandidateDetectionResult.Rejected)
    }

    @Test fun acceptsOnlyMatchingSourceFrameGeometryForResearchDetection() {
        val result = OfflineCoronaryGeometryGate.detectNarrowingCandidates(
            analysis(),
            calibration,
            expectedLumenClassIndex = 1,
            config = CenterlineNarrowingCandidateDetector.Config(
                referenceWindowPoints = 2,
                referenceGapPoints = 2,
                maximumCandidateToReferenceRatio = 0.75,
                minimumConsecutiveCandidatePoints = 2
            )
        )
        assertTrue(result is NarrowingCandidateDetectionResult.Candidates)
    }
}
