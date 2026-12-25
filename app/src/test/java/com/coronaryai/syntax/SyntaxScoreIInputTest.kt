package com.coronaryai.syntax

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class SyntaxScoreIInputTest {
    private fun lesion(
        stenosis: Int = 75,
        diameter: Double = 2.5,
        cto: SyntaxCtoFeatures? = null
    ) = SyntaxLesionInput(
        lesionId = "L1",
        segmentCodes = setOf("6"),
        stenosisPercent = stenosis,
        referenceVesselDiameterMm = diameter,
        chronicTotalOcclusion = cto
    )

    @Test
    fun acceptsEligibleNonOcclusiveLesionAndExplicitReview() {
        val input = SyntaxScoreIInput(
            dominance = SyntaxCoronaryDominance.RIGHT,
            leftAndRightSystemsReviewed = true,
            lesionGroupingConfirmed = true,
            lesions = listOf(lesion())
        )
        assertEquals(1, input.lesions.size)
    }

    @Test
    fun rejectsVesselBelowMinimumReferenceDiameter() {
        assertThrows(IllegalArgumentException::class.java) {
            lesion(diameter = 1.49)
        }
    }

    @Test
    fun rejectsStenosisBelowFiftyPercent() {
        assertThrows(IllegalArgumentException::class.java) {
            lesion(stenosis = 49)
        }
    }

    @Test
    fun requiresCtoMetadataForTotalOcclusion() {
        assertThrows(IllegalArgumentException::class.java) {
            lesion(stenosis = 100)
        }
    }

    @Test
    fun acceptsTotalOcclusionWithExplicitCtoFeatures() {
        val cto = SyntaxCtoFeatures(
            age = SyntaxCtoAge.UNKNOWN,
            bluntStump = true,
            bridgingCollaterals = false,
            nonVisibleDistalSegments = 1,
            sideBranchPattern = SyntaxCtoSideBranchPattern.ONLY_BELOW_1_5_MM,
            sideBranchAtOcclusion = true
        )
        assertEquals(100, lesion(stenosis = 100, cto = cto).stenosisPercent)
    }

    @Test
    fun rejectsUnsupportedMedinaPattern() {
        assertThrows(IllegalArgumentException::class.java) {
            SyntaxBifurcationFeatures("0,0,0", angleBelow70Degrees = false, junction = SyntaxBifurcationJunction.LAD_PROX_MID_D1)
        }
    }

    @Test
    fun requiresBothCoronarySystemsReviewed() {
        assertThrows(IllegalArgumentException::class.java) {
            SyntaxScoreIInput(
                dominance = SyntaxCoronaryDominance.LEFT,
                leftAndRightSystemsReviewed = false,
                lesionGroupingConfirmed = true,
                lesions = listOf(lesion())
            )
        }
    }

    @Test
    fun ctoSideBranchDiameterPatternRequiresExplicitPresenceAtOcclusion() {
        assertThrows(IllegalArgumentException::class.java) {
            SyntaxCtoFeatures(
                age = SyntaxCtoAge.UNKNOWN,
                bluntStump = false,
                bridgingCollaterals = false,
                nonVisibleDistalSegments = 0,
                sideBranchPattern = SyntaxCtoSideBranchPattern.ONLY_BELOW_1_5_MM
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            SyntaxCtoFeatures(
                age = SyntaxCtoAge.UNKNOWN,
                bluntStump = false,
                bridgingCollaterals = false,
                nonVisibleDistalSegments = 0,
                sideBranchPattern = SyntaxCtoSideBranchPattern.NONE,
                sideBranchAtOcclusion = true
            )
        }
    }

    @Test
    fun ctoSideBranchAtLeastOnePointFiveMillimetersRequiresBifurcationReview() {
        val cto = SyntaxCtoFeatures(
            age = SyntaxCtoAge.UNKNOWN,
            bluntStump = false,
            bridgingCollaterals = false,
            nonVisibleDistalSegments = 0,
            sideBranchPattern = SyntaxCtoSideBranchPattern.ONLY_AT_LEAST_1_5_MM,
            sideBranchAtOcclusion = true
        )
        assertThrows(IllegalArgumentException::class.java) {
            SyntaxLesionInput(
                lesionId = "CTO",
                segmentCodes = setOf("6"),
                stenosisPercent = 100,
                referenceVesselDiameterMm = 2.5,
                chronicTotalOcclusion = cto
            )
        }
        val reviewed = SyntaxLesionInput(
            lesionId = "CTO",
            segmentCodes = setOf("6"),
            stenosisPercent = 100,
            referenceVesselDiameterMm = 2.5,
            bifurcation = SyntaxBifurcationFeatures(
                medina = "1,0,0",
                angleBelow70Degrees = false,
                junction = SyntaxBifurcationJunction.LAD_PROX_MID_D1,
                distanceFromBifurcationPointMm = 2.0,
                distalMainVesselDiameterMm = 2.5,
                sideBranchDiameterMm = 2.0
            ),
            chronicTotalOcclusion = cto
        )
        assertEquals(100, reviewed.stenosisPercent)
    }

    @Test
    fun syntaxInputValidatesSerialLesionReviewReferences() {
        val first = SyntaxLesionInput(
            lesionId = "L1", segmentCodes = setOf("6"), stenosisPercent = 75,
            referenceVesselDiameterMm = 2.5
        )
        val second = SyntaxLesionInput(
            lesionId = "L2", segmentCodes = setOf("7"), stenosisPercent = 80,
            referenceVesselDiameterMm = 2.5
        )
        assertThrows(IllegalArgumentException::class.java) {
            SyntaxScoreIInput(
                dominance = SyntaxCoronaryDominance.RIGHT,
                leftAndRightSystemsReviewed = true,
                lesionGroupingConfirmed = true,
                lesions = listOf(first, second),
                lesionSeparationReviews = listOf(
                    SyntaxLesionSeparationReview("L1", "UNKNOWN", 4.0)
                )
            )
        }
        val accepted = SyntaxScoreIInput(
            dominance = SyntaxCoronaryDominance.RIGHT,
            leftAndRightSystemsReviewed = true,
            lesionGroupingConfirmed = true,
            lesions = listOf(first, second),
            lesionSeparationReviews = listOf(
                SyntaxLesionSeparationReview(
                    "L1", "L2", 4.0,
                    specialistDecision = SyntaxLesionGroupingDecision.SEPARATE_LESIONS
                )
            )
        )
        assertEquals(1, accepted.lesionSeparationReviews.size)
    }





    @Test
    fun rejectsNegativeProximalBendCounts() {
        assertThrows(IllegalArgumentException::class.java) {
            SyntaxLesionInput(
                lesionId = "BAD-BENDS",
                segmentCodes = setOf("6"),
                stenosisPercent = 75,
                referenceVesselDiameterMm = 2.5,
                proximalBendsAtLeast90Degrees = -1
            )
        }
    }

    @Test
    fun aortoOstialRequiresMeasuredDistanceWithinThreeMillimetres() {
        assertThrows(IllegalArgumentException::class.java) {
            SyntaxLesionInput(
                lesionId = "OSTIAL-MISSING",
                segmentCodes = setOf("5"),
                stenosisPercent = 75,
                referenceVesselDiameterMm = 3.5,
                aortoOstial = true
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            SyntaxLesionInput(
                lesionId = "OSTIAL-FAR",
                segmentCodes = setOf("5"),
                stenosisPercent = 75,
                referenceVesselDiameterMm = 3.5,
                aortoOstial = true,
                aortoOstialDistanceFromOriginMm = 3.01
            )
        }
        val accepted = SyntaxLesionInput(
            lesionId = "OSTIAL-VALID",
            segmentCodes = setOf("5"),
            stenosisPercent = 75,
            referenceVesselDiameterMm = 3.5,
            aortoOstial = true,
            aortoOstialDistanceFromOriginMm = 3.0
        )
        assertEquals(true, accepted.aortoOstial)
    }

    @Test
    fun doubleOstiumAortoOstialUsesLeftCoronarySegmentsOnly() {
        val accepted = SyntaxLesionInput(
            lesionId = "DOUBLE-OSTIUM",
            segmentCodes = setOf("6"),
            stenosisPercent = 75,
            referenceVesselDiameterMm = 3.0,
            aortoOstial = true,
            doubleOstium = true,
            aortoOstialDistanceFromOriginMm = 2.0
        )
        assertEquals(true, accepted.doubleOstium)
        assertThrows(IllegalArgumentException::class.java) {
            SyntaxLesionInput(
                lesionId = "WRONG-DOUBLE-OSTIUM",
                segmentCodes = setOf("1"),
                stenosisPercent = 75,
                referenceVesselDiameterMm = 3.0,
                aortoOstial = true,
                doubleOstium = true,
                aortoOstialDistanceFromOriginMm = 2.0
            )
        }
    }

    @Test
    fun diffuseSmallVesselObservationMustReferenceKnownProximalLesion() {
        val knownLesion = SyntaxLesionInput(
            lesionId = "L1",
            segmentCodes = setOf("6"),
            stenosisPercent = 75,
            referenceVesselDiameterMm = 2.5
        )
        assertThrows(IllegalArgumentException::class.java) {
            SyntaxScoreIInput(
                dominance = SyntaxCoronaryDominance.RIGHT,
                leftAndRightSystemsReviewed = true,
                lesionGroupingConfirmed = true,
                lesions = listOf(knownLesion),
                diffuseSmallVesselSegments = listOf(
                    SyntaxDiffuseSmallVesselSegment("8", 80.0, "UNKNOWN", confirmedDistalToAssociatedLesion = true)
                )
            )
        }
    }

    @Test
    fun rejectsMoreThanTwelveLesionsInOneScore() {
        val lesions = (1..13).map { index ->
            SyntaxLesionInput(
                lesionId = "L$index",
                segmentCodes = setOf("6"),
                stenosisPercent = 75,
                referenceVesselDiameterMm = 2.5
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            SyntaxScoreIInput(
                dominance = SyntaxCoronaryDominance.RIGHT,
                leftAndRightSystemsReviewed = true,
                lesionGroupingConfirmed = true,
                lesions = lesions
            )
        }
    }


    @Test
    fun rejectsMedinaPatternThatDoesNotMatchDiseasedJunctionSegments() {
        assertThrows(IllegalArgumentException::class.java) {
            SyntaxLesionInput(
                lesionId = "BIF",
                segmentCodes = setOf("6"),
                stenosisPercent = 75,
                referenceVesselDiameterMm = 2.5,
                bifurcation = SyntaxBifurcationFeatures(
                    medina = "1,1,0",
                    angleBelow70Degrees = false,
                    junction = SyntaxBifurcationJunction.LAD_PROX_MID_D1,
                    distanceFromBifurcationPointMm = 2.0,
                    distalMainVesselDiameterMm = 2.5,
                    sideBranchDiameterMm = 2.0
                )
            )
        }
    }


    @Test
    fun leftMainMedinaOrderCanReflectSpecialistSideBranchDesignation() {
        val feature = SyntaxBifurcationFeatures(
            medina = "1,0,1",
            angleBelow70Degrees = false,
            junction = SyntaxBifurcationJunction.LM_LAD_LCX,
            distanceFromBifurcationPointMm = 2.0,
            medinaSegmentOrder = listOf("5", "11", "6"),
            distalMainVesselDiameterMm = 2.5,
            sideBranchDiameterMm = 2.0
        )
        val input = SyntaxLesionInput(
            lesionId = "LM-BIF",
            segmentCodes = setOf("5", "6"),
            stenosisPercent = 75,
            referenceVesselDiameterMm = 3.5,
            bifurcation = feature
        )
        assertEquals(2, input.segmentCodes.size)
    }

    @Test
    fun rejectsUnsupportedMedinaOrderForNonLeftMainJunction() {
        assertThrows(IllegalArgumentException::class.java) {
            SyntaxBifurcationFeatures(
                medina = "1,0,0",
                angleBelow70Degrees = false,
                junction = SyntaxBifurcationJunction.LAD_PROX_MID_D1,
                distanceFromBifurcationPointMm = 2.0,
                medinaSegmentOrder = listOf("6", "9", "7"),
                distalMainVesselDiameterMm = 2.5,
                sideBranchDiameterMm = 2.0
            )
        }
    }

    @Test
    fun trifurcationRequiresMeasuredDiameterForEveryDiseasedSegment() {
        assertThrows(IllegalArgumentException::class.java) {
            SyntaxLesionInput(
                lesionId = "TRI-MISSING",
                segmentCodes = setOf("5"),
                stenosisPercent = 75,
                referenceVesselDiameterMm = 2.5,
                trifurcationDiseasedSegmentCount = 1,
                trifurcationJunction = SyntaxTrifurcationJunction.LM_LAD_LCX_INTERMEDIATE
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            SyntaxLesionInput(
                lesionId = "TRI-SMALL",
                segmentCodes = setOf("5"),
                stenosisPercent = 75,
                referenceVesselDiameterMm = 2.5,
                trifurcationDiseasedSegmentCount = 1,
                trifurcationJunction = SyntaxTrifurcationJunction.LM_LAD_LCX_INTERMEDIATE,
                trifurcationBranchDiametersMm = listOf(2.5, 1.49, 2.2)
            )
        }
        val accepted = SyntaxLesionInput(
            lesionId = "TRI-VALID",
            segmentCodes = setOf("5", "6"),
            stenosisPercent = 75,
            referenceVesselDiameterMm = 2.5,
            trifurcationDiseasedSegmentCount = 2,
            trifurcationJunction = SyntaxTrifurcationJunction.LM_LAD_LCX_INTERMEDIATE,
            trifurcationBranchDiametersMm = listOf(2.5, 1.5, 1.8)
        )
        assertEquals(3, accepted.trifurcationBranchDiametersMm.size)
    }

    @Test
    fun trifurcationRequiresExactlyThreeMeasuredBranches() {
        assertThrows(IllegalArgumentException::class.java) {
            SyntaxLesionInput(
                lesionId = "TRI-MISMATCH",
                segmentCodes = setOf("5", "6"),
                stenosisPercent = 75,
                referenceVesselDiameterMm = 2.5,
                trifurcationDiseasedSegmentCount = 2,
                trifurcationJunction = SyntaxTrifurcationJunction.LM_LAD_LCX_INTERMEDIATE,
                trifurcationBranchDiametersMm = listOf(2.5, 2.4)
            )
        }
    }

    @Test
    fun diffuseSmallVesselRequiresExplicitDistalConfirmation() {
        assertThrows(IllegalArgumentException::class.java) {
            SyntaxDiffuseSmallVesselSegment(
                segmentCode = "8",
                percentLengthBelow2mm = 80.0,
                associatedLesionId = "L1",
                confirmedDistalToAssociatedLesion = false
            )
        }
    }

}
