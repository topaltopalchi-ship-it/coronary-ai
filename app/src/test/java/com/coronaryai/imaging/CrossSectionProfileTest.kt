package com.coronaryai.imaging

import org.junit.Assert.*
import org.junit.Test

class CrossSectionProfileTest {
    private fun provenance(
        kind: CrossSectionEvidenceKind = CrossSectionEvidenceKind.MULTIVIEW_ANGIOGRAPHY_ESTIMATE,
        views: List<String> = listOf("RAO-30", "LAO-45")
    ) = CrossSectionProfileProvenance(
        profileId = "profile-1",
        sourceStudyId = "study-1",
        reconstructionModelId = "reconstruction-model",
        reconstructionModelRevision = "sha256:immutable-revision",
        calibrationId = "calibration-1",
        sourceViewIds = views,
        evidenceKind = kind
    )

    private fun angioStations() = listOf(
        CrossSectionStation(0.0, 3.2, null, null, 0.94),
        CrossSectionStation(1.0, 2.1, null, null, 0.91),
        CrossSectionStation(2.0, 1.4, null, null, 0.89),
        CrossSectionStation(3.0, 2.8, null, null, 0.92)
    )

    @Test fun acceptsCalibratedMultiViewEquivalentDiameterProfile() {
        val result = CrossSectionProfileValidator.validate(provenance(), angioStations())
        assertTrue(result is CrossSectionProfileValidation.Accepted)
        val profile = (result as CrossSectionProfileValidation.Accepted).profile
        assertEquals(4, profile.stationCount)
        assertFalse(profile.hasMeasuredTransverseContours)
        assertTrue(profile.researchOnly)
        assertFalse(profile.clinicalInterpretationAllowed)
    }

    @Test fun rejectsAngiographyClaimingMeasuredContourOrCalciumArc() {
        val stations = angioStations().toMutableList()
        stations[1] = stations[1].copy(
            measuredContourMm = (0 until 8).map { it.toDouble() to it.toDouble() }
        )
        val contourResult = CrossSectionProfileValidator.validate(provenance(), stations)
        assertTrue(contourResult is CrossSectionProfileValidation.Rejected)

        stations[1] = angioStations()[1].copy(calciumArcDegrees = 120.0)
        val calciumResult = CrossSectionProfileValidator.validate(provenance(), stations)
        assertTrue(calciumResult is CrossSectionProfileValidation.Rejected)
    }

    @Test fun acceptsMeasuredIvusContourWithExplicitEvidenceKind() {
        val contour = listOf(
            1.0 to 0.0, 0.7 to 0.7, 0.0 to 1.0, -0.7 to 0.7,
            -1.0 to 0.0, -0.7 to -0.7, 0.0 to -1.0, 0.7 to -0.7
        )
        val stations = listOf(
            CrossSectionStation(0.0, 2.0, contour, 90.0, 0.98),
            CrossSectionStation(1.0, 1.5, contour, 180.0, 0.97),
            CrossSectionStation(2.0, 1.8, contour, 120.0, 0.96)
        )
        val result = CrossSectionProfileValidator.validate(
            provenance(CrossSectionEvidenceKind.IVUS_MEASURED),
            stations
        )
        assertTrue(result is CrossSectionProfileValidation.Accepted)
        assertTrue((result as CrossSectionProfileValidation.Accepted).profile.hasMeasuredTransverseContours)
    }

    @Test fun rejectsMissingOrDuplicateViews() {
        assertTrue(
            CrossSectionProfileValidator.validate(provenance(views = listOf("RAO-30")), angioStations())
                is CrossSectionProfileValidation.Rejected
        )
        assertTrue(
            CrossSectionProfileValidator.validate(provenance(views = listOf("RAO-30", "RAO-30")), angioStations())
                is CrossSectionProfileValidation.Rejected
        )
    }

    @Test fun rejectsUnorderedStationsAndInvalidConfidence() {
        val unordered = listOf(
            CrossSectionStation(0.0, 3.0, null, null, 0.9),
            CrossSectionStation(2.0, 2.0, null, null, 0.9),
            CrossSectionStation(1.0, 1.5, null, null, 0.9)
        )
        assertTrue(
            CrossSectionProfileValidator.validate(provenance(), unordered)
                is CrossSectionProfileValidation.Rejected
        )
        val invalidConfidence = angioStations().toMutableList()
        invalidConfidence[2] = invalidConfidence[2].copy(confidence = Double.NaN)
        assertTrue(
            CrossSectionProfileValidator.validate(provenance(), invalidConfidence)
                is CrossSectionProfileValidation.Rejected
        )
    }

    @Test fun rejectsIvusProfileWithoutMeasuredContour() {
        val result = CrossSectionProfileValidator.validate(
            provenance(CrossSectionEvidenceKind.IVUS_MEASURED),
            angioStations()
        )
        assertTrue(result is CrossSectionProfileValidation.Rejected)
    }
}
