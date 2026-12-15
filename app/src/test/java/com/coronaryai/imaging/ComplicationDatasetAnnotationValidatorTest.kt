package com.coronaryai.imaging

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ComplicationDatasetAnnotationValidatorTest {

    private val hash = "a".repeat(64)

    private fun assessment(
        reviewer: String,
        label: ComplicationAnnotationLabel,
        boxes: List<NormalizedEvidenceBox> =
            if (label == ComplicationAnnotationLabel.PRESENT)
                listOf(NormalizedEvidenceBox(0, 0.2, 0.2, 0.4, 0.5))
            else emptyList(),
        temporalEvidence: ComplicationTemporalEvidence = ComplicationTemporalEvidence()
    ) = ComplicationExpertAssessment(
        reviewerKey = reviewer,
        discipline = ComplicationReviewerDiscipline.INTERVENTIONAL_CARDIOLOGY,
        label = label,
        reviewedAtEpochMillis = 1_700_000_000_000L,
        evidenceBoxes = boxes,
        temporalEvidence = temporalEvidence,
        rationaleCode = "VISIBLE_FINDING"
    )

    private fun case(
        key: String = "case-1",
        subject: String = "subject-pseudo-1",
        split: ComplicationDatasetSplit = ComplicationDatasetSplit.TRAIN,
        mode: ComplicationInputMode = ComplicationInputMode.STILL_IMAGE,
        type: CoronaryComplicationType = CoronaryComplicationType.DISSECTION,
        assessments: List<ComplicationExpertAssessment> = listOf(
            assessment("reviewer-a", ComplicationAnnotationLabel.PRESENT),
            assessment("reviewer-b", ComplicationAnnotationLabel.PRESENT)
        )
    ) = ComplicationDatasetCase(
        caseKey = key,
        subjectGroupKey = subject,
        sourceKey = "source-1",
        sourceSha256 = hash,
        sourceMode = mode,
        viewIdentifier = "LAO-CRA",
        vesselSegmentId = "LAD-7",
        complicationType = type,
        split = split,
        sourceFrameIndices = if (mode == ComplicationInputMode.STILL_IMAGE) listOf(0) else listOf(0, 1),
        deidentified = true,
        governanceApprovalReference = "IRB_APPROVAL_2026_01",
        assessments = assessments
    )

    @Test
    fun twoIndependentPositiveReviewsProduceLocalizedResearchConsensus() {
        val result = ComplicationDatasetAnnotationValidator.validate(case())
        assertEquals(ComplicationAnnotationConsensus.CONSENSUS_CONFIRMED_PRESENT, result.consensus)
        assertTrue(result.issues.isEmpty())
        assertTrue(result.researchOnly)
    }

    @Test
    fun positiveLabelWithoutLocalizedEvidenceIsInvalid() {
        val result = ComplicationDatasetAnnotationValidator.validate(
            case(assessments = listOf(
                assessment("reviewer-a", ComplicationAnnotationLabel.PRESENT, emptyList()),
                assessment("reviewer-b", ComplicationAnnotationLabel.PRESENT)
            ))
        )
        assertEquals(ComplicationAnnotationConsensus.INVALID, result.consensus)
    }

    @Test
    fun disagreementRequiresAdjudication() {
        val result = ComplicationDatasetAnnotationValidator.validate(
            case(assessments = listOf(
                assessment("reviewer-a", ComplicationAnnotationLabel.PRESENT),
                assessment("reviewer-b", ComplicationAnnotationLabel.ABSENT)
            ))
        )
        assertEquals(ComplicationAnnotationConsensus.ADJUDICATION_REQUIRED, result.consensus)
    }

    @Test
    fun independentThirdReviewerCanResolveDisagreement() {
        val result = ComplicationDatasetAnnotationValidator.validate(
            case(
                assessments = listOf(
                    assessment("reviewer-a", ComplicationAnnotationLabel.PRESENT),
                    assessment("reviewer-b", ComplicationAnnotationLabel.ABSENT)
                )
            ).copy(
                adjudication = ComplicationAdjudication(
                    adjudicatorKey = "reviewer-c",
                    finalLabel = ComplicationAnnotationLabel.PRESENT,
                    reviewedAtEpochMillis = 1_700_000_100_000L,
                    evidenceBoxes = listOf(NormalizedEvidenceBox(0, 0.25, 0.25, 0.45, 0.55)),
                    rationaleCode = "ADJUDICATED_FINDING"
                )
            )
        )
        assertEquals(ComplicationAnnotationConsensus.ADJUDICATED_PRESENT, result.consensus)
        assertTrue(result.issues.isEmpty())
    }

    @Test
    fun adjudicationMustFollowAllInitialExpertAssessments() {
        val result = ComplicationDatasetAnnotationValidator.validate(
            case(
                assessments = listOf(
                    assessment("reviewer-a", ComplicationAnnotationLabel.PRESENT),
                    assessment("reviewer-b", ComplicationAnnotationLabel.ABSENT)
                )
            ).copy(
                adjudication = ComplicationAdjudication(
                    adjudicatorKey = "reviewer-c",
                    finalLabel = ComplicationAnnotationLabel.PRESENT,
                    reviewedAtEpochMillis = 1_700_000_000_000L,
                    evidenceBoxes = listOf(NormalizedEvidenceBox(0, 0.25, 0.25, 0.45, 0.55)),
                    rationaleCode = "ADJUDICATED_FINDING"
                )
            )
        )
        assertEquals(ComplicationAnnotationConsensus.INVALID, result.consensus)
        assertTrue(result.issues.any { it.contains("must occur after all initial expert assessments") })
    }

    @Test
    fun adjudicatorMustBeIndependentAndOnlyResolveDisagreement() {
        val disagreement = listOf(
            assessment("reviewer-a", ComplicationAnnotationLabel.PRESENT),
            assessment("reviewer-b", ComplicationAnnotationLabel.ABSENT)
        )
        val reusedReviewer = ComplicationDatasetAnnotationValidator.validate(
            case(assessments = disagreement).copy(
                adjudication = ComplicationAdjudication(
                    adjudicatorKey = "reviewer-a",
                    finalLabel = ComplicationAnnotationLabel.ABSENT,
                    reviewedAtEpochMillis = 1_700_000_100_000L,
                    rationaleCode = "ADJUDICATED_ABSENCE"
                )
            )
        )
        assertEquals(ComplicationAnnotationConsensus.INVALID, reusedReviewer.consensus)

        val unnecessary = ComplicationDatasetAnnotationValidator.validate(
            case().copy(
                adjudication = ComplicationAdjudication(
                    adjudicatorKey = "reviewer-c",
                    finalLabel = ComplicationAnnotationLabel.PRESENT,
                    reviewedAtEpochMillis = 1_700_000_100_000L,
                    evidenceBoxes = listOf(NormalizedEvidenceBox(0, 0.2, 0.2, 0.4, 0.5)),
                    rationaleCode = "UNNECESSARY_ADJUDICATION"
                )
            )
        )
        assertEquals(ComplicationAnnotationConsensus.INVALID, unnecessary.consensus)
    }

    @Test
    fun oneReviewIsNotEnoughForConsensus() {
        val result = ComplicationDatasetAnnotationValidator.validate(
            case(assessments = listOf(
                assessment("reviewer-a", ComplicationAnnotationLabel.PRESENT)
            ))
        )
        assertEquals(ComplicationAnnotationConsensus.NEEDS_SECOND_REVIEW, result.consensus)
    }

    @Test
    fun unanimousAbsentReviewsAreRepresentedSeparately() {
        val result = ComplicationDatasetAnnotationValidator.validate(
            case(assessments = listOf(
                assessment("reviewer-a", ComplicationAnnotationLabel.ABSENT),
                assessment("reviewer-b", ComplicationAnnotationLabel.ABSENT)
            ))
        )
        assertEquals(ComplicationAnnotationConsensus.CONSENSUS_CONFIRMED_ABSENT, result.consensus)
    }

    @Test
    fun rejectsEvidenceCoordinatesOutsideNormalizedFrameOrWrongFrame() {
        val badBox = NormalizedEvidenceBox(
            frameIndex = 7, xMin = -0.1, yMin = 0.2, xMax = 0.4, yMax = 0.5
        )
        val result = ComplicationDatasetAnnotationValidator.validate(
            case(assessments = listOf(
                assessment("reviewer-a", ComplicationAnnotationLabel.PRESENT, listOf(badBox)),
                assessment("reviewer-b", ComplicationAnnotationLabel.PRESENT)
            ))
        )
        assertEquals(ComplicationAnnotationConsensus.INVALID, result.consensus)
    }

    @Test
    fun perforationRequiresCineSequence() {
        val result = ComplicationDatasetAnnotationValidator.validate(
            case(type = CoronaryComplicationType.PERFORATION)
        )
        assertEquals(ComplicationAnnotationConsensus.INVALID, result.consensus)
    }

    @Test
    fun positivePerforationRequiresExtravascularContrastEvidence() {
        val noEvidence = ComplicationDatasetAnnotationValidator.validate(
            case(
                mode = ComplicationInputMode.CINE_SEQUENCE,
                type = CoronaryComplicationType.PERFORATION
            )
        )
        assertEquals(ComplicationAnnotationConsensus.INVALID, noEvidence.consensus)

        val evidence = ComplicationTemporalEvidence(extravascularContrastEvidence = true)
        val accepted = ComplicationDatasetAnnotationValidator.validate(
            case(
                mode = ComplicationInputMode.CINE_SEQUENCE,
                type = CoronaryComplicationType.PERFORATION,
                assessments = listOf(
                    assessment("reviewer-a", ComplicationAnnotationLabel.PRESENT, temporalEvidence = evidence),
                    assessment("reviewer-b", ComplicationAnnotationLabel.PRESENT, temporalEvidence = evidence)
                )
            )
        )
        assertEquals(ComplicationAnnotationConsensus.CONSENSUS_CONFIRMED_PRESENT, accepted.consensus)
    }

    @Test
    fun positiveMyocardialBridgeRequiresSystoleDiastoleAndCompressionRelease() {
        val incomplete = ComplicationDatasetAnnotationValidator.validate(
            case(
                mode = ComplicationInputMode.CINE_SEQUENCE,
                type = CoronaryComplicationType.MYOCARDIAL_BRIDGE
            )
        )
        assertEquals(ComplicationAnnotationConsensus.INVALID, incomplete.consensus)

        val evidence = ComplicationTemporalEvidence(
            cardiacPhaseByFrame = mapOf(0 to CardiacPhase.SYSTOLE, 1 to CardiacPhase.DIASTOLE),
            systolicCompressionEvidence = true,
            diastolicReleaseEvidence = true
        )
        val accepted = ComplicationDatasetAnnotationValidator.validate(
            case(
                mode = ComplicationInputMode.CINE_SEQUENCE,
                type = CoronaryComplicationType.MYOCARDIAL_BRIDGE,
                assessments = listOf(
                    assessment("reviewer-a", ComplicationAnnotationLabel.PRESENT, temporalEvidence = evidence),
                    assessment("reviewer-b", ComplicationAnnotationLabel.PRESENT, temporalEvidence = evidence)
                )
            )
        )
        assertEquals(ComplicationAnnotationConsensus.CONSENSUS_CONFIRMED_PRESENT, accepted.consensus)
    }

    @Test
    fun rejectsNonDeidentifiedOrUnapprovedSource() {
        val notDeidentified = case().copy(deidentified = false)
        val missingGovernance = case().copy(governanceApprovalReference = "")
        assertEquals(
            ComplicationAnnotationConsensus.INVALID,
            ComplicationDatasetAnnotationValidator.validate(notDeidentified).consensus
        )
        assertEquals(
            ComplicationAnnotationConsensus.INVALID,
            ComplicationDatasetAnnotationValidator.validate(missingGovernance).consensus
        )
    }

    @Test
    fun patientGroupCannotLeakAcrossTrainValidationAndTest() {
        val cases = listOf(
            case(key = "case-train", subject = "same-person", split = ComplicationDatasetSplit.TRAIN),
            case(key = "case-test", subject = "same-person", split = ComplicationDatasetSplit.TEST)
        )
        assertTrue(ComplicationDatasetSplitValidator.validate(cases).isNotEmpty())
    }

    @Test
    fun samePatientGroupMayHaveMultipleCasesWithinOneSplit() {
        val cases = listOf(
            case(key = "case-a", subject = "same-person", split = ComplicationDatasetSplit.TRAIN),
            case(key = "case-b", subject = "same-person", split = ComplicationDatasetSplit.TRAIN)
        )
        assertTrue(ComplicationDatasetSplitValidator.validate(cases).isEmpty())
    }

    @Test
    fun rejectsDuplicateReviewerIdentityAndMalformedHash() {
        val duplicateReviewer = case(assessments = listOf(
            assessment("reviewer-a", ComplicationAnnotationLabel.PRESENT),
            assessment("reviewer-a", ComplicationAnnotationLabel.PRESENT)
        ))
        val malformedHash = case().copy(sourceSha256 = "not-a-sha")
        assertEquals(
            ComplicationAnnotationConsensus.INVALID,
            ComplicationDatasetAnnotationValidator.validate(duplicateReviewer).consensus
        )
        assertEquals(
            ComplicationAnnotationConsensus.INVALID,
            ComplicationDatasetAnnotationValidator.validate(malformedHash).consensus
        )
    }
}
