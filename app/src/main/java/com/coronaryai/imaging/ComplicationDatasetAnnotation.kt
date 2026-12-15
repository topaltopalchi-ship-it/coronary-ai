package com.coronaryai.imaging

/**
 * Research dataset annotation contract. All subject identifiers must be
 * pseudonymous keys; direct identifiers and free-text clinical notes must not
 * be stored in this structure.
 */
enum class ComplicationDatasetSplit { TRAIN, VALIDATION, TEST, EXCLUDED }
enum class ComplicationAnnotationLabel { PRESENT, ABSENT, INDETERMINATE }
enum class ComplicationReviewerDiscipline {
    INTERVENTIONAL_CARDIOLOGY,
    CARDIAC_IMAGING,
    OTHER_QUALIFIED_REVIEWER
}
enum class ComplicationAnnotationConsensus {
    NEEDS_SECOND_REVIEW,
    CONSENSUS_CONFIRMED_PRESENT,
    CONSENSUS_CONFIRMED_ABSENT,
    ADJUDICATION_REQUIRED,
    ADJUDICATED_PRESENT,
    ADJUDICATED_ABSENT,
    ADJUDICATED_INDETERMINATE,
    INDETERMINATE,
    INVALID
}
enum class AnnotationCoordinateSpace { NORMALIZED_SOURCE_FRAME }

data class NormalizedEvidenceBox(
    val frameIndex: Int,
    val xMin: Double,
    val yMin: Double,
    val xMax: Double,
    val yMax: Double,
    val coordinateSpace: AnnotationCoordinateSpace = AnnotationCoordinateSpace.NORMALIZED_SOURCE_FRAME
)

data class ComplicationTemporalEvidence(
    val cardiacPhaseByFrame: Map<Int, CardiacPhase> = emptyMap(),
    val extravascularContrastEvidence: Boolean = false,
    val systolicCompressionEvidence: Boolean = false,
    val diastolicReleaseEvidence: Boolean = false
)

data class ComplicationExpertAssessment(
    /** Pseudonymous reviewer key; never a name, email, or employee identifier. */
    val reviewerKey: String,
    val discipline: ComplicationReviewerDiscipline,
    val label: ComplicationAnnotationLabel,
    val reviewedAtEpochMillis: Long,
    val evidenceBoxes: List<NormalizedEvidenceBox> = emptyList(),
    val temporalEvidence: ComplicationTemporalEvidence = ComplicationTemporalEvidence(),
    /** Controlled code only; do not put patient notes or identifying text here. */
    val rationaleCode: String
)

data class ComplicationAdjudication(
    /** Pseudonymous adjudicator key; must be independent of the initial reviewers. */
    val adjudicatorKey: String,
    val finalLabel: ComplicationAnnotationLabel,
    val reviewedAtEpochMillis: Long,
    val evidenceBoxes: List<NormalizedEvidenceBox> = emptyList(),
    val temporalEvidence: ComplicationTemporalEvidence = ComplicationTemporalEvidence(),
    val rationaleCode: String
)

data class ComplicationDatasetCase(
    val caseKey: String,
    /** Stable pseudonymous patient-group key used to prevent patient-level split leakage. */
    val subjectGroupKey: String,
    val sourceKey: String,
    /** SHA-256 of the de-identified source asset, lowercase hexadecimal. */
    val sourceSha256: String,
    val sourceMode: ComplicationInputMode,
    val viewIdentifier: String,
    val vesselSegmentId: String,
    val complicationType: CoronaryComplicationType,
    val split: ComplicationDatasetSplit,
    val sourceFrameIndices: List<Int>,
    val deidentified: Boolean,
    /** Ethics approval, consent, or documented waiver reference; no patient data. */
    val governanceApprovalReference: String,
    val assessments: List<ComplicationExpertAssessment>,
    val adjudication: ComplicationAdjudication? = null
)

data class ComplicationAnnotationValidation(
    val consensus: ComplicationAnnotationConsensus,
    val issues: List<String>,
    val researchOnly: Boolean = true,
    val clinicalDiagnosisEstablished: Boolean = false
)

object ComplicationDatasetAnnotationValidator {
    private val sha256Pattern = Regex("^[a-f0-9]{64}$")
    private val rationalePattern = Regex("^[A-Z0-9_]{2,48}$")

    fun validate(case: ComplicationDatasetCase): ComplicationAnnotationValidation {
        val issues = mutableListOf<String>()
        if (case.caseKey.isBlank()) issues += "Case key is required."
        if (case.subjectGroupKey.isBlank()) issues += "A pseudonymous subject-group key is required."
        if (case.sourceKey.isBlank()) issues += "Source key is required."
        if (!sha256Pattern.matches(case.sourceSha256)) issues += "Source SHA-256 must be 64 lowercase hexadecimal characters."
        if (case.viewIdentifier.isBlank()) issues += "Acquisition view is required."
        if (case.vesselSegmentId.isBlank()) issues += "Vessel segment localization is required."
        if (!case.deidentified) issues += "Only de-identified source assets may enter this research dataset."
        if (case.governanceApprovalReference.isBlank()) issues += "Ethics approval, consent, or waiver reference is required."
        if (case.sourceFrameIndices.isEmpty() || case.sourceFrameIndices.any { it < 0 } ||
            case.sourceFrameIndices.distinct().size != case.sourceFrameIndices.size
        ) issues += "Source frame indices must be non-empty, non-negative, and unique."

        if (case.sourceMode == ComplicationInputMode.CINE_SEQUENCE &&
            case.sourceFrameIndices.size < 2
        ) issues += "Cine annotations require at least two source frames."
        if (case.complicationType != CoronaryComplicationType.DISSECTION &&
            case.sourceMode != ComplicationInputMode.CINE_SEQUENCE
        ) issues += "Perforation and myocardial-bridge annotations require Cine sequences."

        if (case.assessments.isEmpty()) issues += "At least one expert assessment is required."
        if (case.assessments.any { it.reviewerKey.isBlank() }) issues += "Reviewer keys must be pseudonymous and non-empty."
        if (case.assessments.map { it.reviewerKey }.distinct().size != case.assessments.size) {
            issues += "Independent assessments must come from distinct reviewer keys."
        }
        if (case.assessments.any { it.reviewedAtEpochMillis <= 0L }) {
            issues += "Every assessment requires a valid review timestamp."
        }
        if (case.assessments.any { !rationalePattern.matches(it.rationaleCode) }) {
            issues += "Rationale must use a controlled code, not free-text notes."
        }

        val validFrameSet = case.sourceFrameIndices.toSet()
        case.assessments.forEach { assessment ->
            if (assessment.evidenceBoxes.any { box ->
                    box.frameIndex !in validFrameSet ||
                        box.coordinateSpace != AnnotationCoordinateSpace.NORMALIZED_SOURCE_FRAME ||
                        !box.xMin.isFinite() || !box.yMin.isFinite() ||
                        !box.xMax.isFinite() || !box.yMax.isFinite() ||
                        box.xMin < 0.0 || box.yMin < 0.0 ||
                        box.xMax > 1.0 || box.yMax > 1.0 ||
                        box.xMin >= box.xMax || box.yMin >= box.yMax
                }
            ) issues += "Evidence boxes must be valid normalized regions on frames belonging to this case."
            if (assessment.label == ComplicationAnnotationLabel.PRESENT &&
                assessment.evidenceBoxes.isEmpty()
            ) issues += "A positive expert label requires at least one localized evidence box."
            if (assessment.label == ComplicationAnnotationLabel.ABSENT &&
                assessment.evidenceBoxes.isNotEmpty()
            ) issues += "An absent label must not contain positive-finding evidence boxes."

            val temporal = assessment.temporalEvidence
            if (temporal.cardiacPhaseByFrame.keys.any { it !in validFrameSet }) {
                issues += "Cardiac-phase labels must reference frames belonging to this case."
            }
            if (temporal.cardiacPhaseByFrame.values.any { it == CardiacPhase.UNKNOWN } &&
                case.complicationType == CoronaryComplicationType.MYOCARDIAL_BRIDGE &&
                assessment.label == ComplicationAnnotationLabel.PRESENT
            ) issues += "Positive myocardial-bridge labels cannot use UNKNOWN cardiac phase."
            if (assessment.label == ComplicationAnnotationLabel.PRESENT &&
                case.complicationType == CoronaryComplicationType.PERFORATION &&
                !temporal.extravascularContrastEvidence
            ) issues += "Positive perforation labels require extravascular contrast evidence."
            if (assessment.label == ComplicationAnnotationLabel.PRESENT &&
                case.complicationType == CoronaryComplicationType.MYOCARDIAL_BRIDGE
            ) {
                val phases = temporal.cardiacPhaseByFrame.values.toSet()
                if (CardiacPhase.SYSTOLE !in phases || CardiacPhase.DIASTOLE !in phases ||
                    !temporal.systolicCompressionEvidence || !temporal.diastolicReleaseEvidence
                ) issues += "Positive myocardial-bridge labels require systolic/diastolic phases and compression/release evidence."
            }
        }

        case.adjudication?.let { adjudication ->
            if (case.assessments.size < 2) {
                issues += "Adjudication requires at least two independent initial assessments."
            }
            if (adjudication.adjudicatorKey.isBlank() ||
                adjudication.adjudicatorKey in case.assessments.map { it.reviewerKey }
            ) issues += "Adjudicator must have a distinct pseudonymous key from the initial reviewers."
            if (adjudication.reviewedAtEpochMillis <= 0L) {
                issues += "Adjudication requires a valid review timestamp."
            }
            val latestInitialReview = case.assessments.maxOfOrNull { it.reviewedAtEpochMillis }
            if (latestInitialReview != null && adjudication.reviewedAtEpochMillis <= latestInitialReview) {
                issues += "Adjudication must occur after all initial expert assessments."
            }
            if (!rationalePattern.matches(adjudication.rationaleCode)) {
                issues += "Adjudication rationale must use a controlled code."
            }
            if (adjudication.finalLabel == ComplicationAnnotationLabel.PRESENT &&
                adjudication.evidenceBoxes.isEmpty()
            ) issues += "A positive adjudication requires localized evidence."
            if (adjudication.finalLabel == ComplicationAnnotationLabel.ABSENT &&
                adjudication.evidenceBoxes.isNotEmpty()
            ) issues += "An absent adjudication must not contain positive-finding evidence boxes."
            if (adjudication.evidenceBoxes.any { box ->
                    box.frameIndex !in validFrameSet ||
                        box.coordinateSpace != AnnotationCoordinateSpace.NORMALIZED_SOURCE_FRAME ||
                        !box.xMin.isFinite() || !box.yMin.isFinite() ||
                        !box.xMax.isFinite() || !box.yMax.isFinite() ||
                        box.xMin < 0.0 || box.yMin < 0.0 ||
                        box.xMax > 1.0 || box.yMax > 1.0 ||
                        box.xMin >= box.xMax || box.yMin >= box.yMax
                }
            ) issues += "Adjudication evidence boxes must be valid normalized regions on source frames."
            val adjudicatedTemporal = adjudication.temporalEvidence
            if (adjudicatedTemporal.cardiacPhaseByFrame.keys.any { it !in validFrameSet }) {
                issues += "Adjudication cardiac-phase labels must reference frames belonging to this case."
            }
            if (adjudication.finalLabel == ComplicationAnnotationLabel.PRESENT &&
                case.complicationType == CoronaryComplicationType.PERFORATION &&
                !adjudicatedTemporal.extravascularContrastEvidence
            ) issues += "Positive perforation adjudication requires extravascular contrast evidence."
            if (adjudication.finalLabel == ComplicationAnnotationLabel.PRESENT &&
                case.complicationType == CoronaryComplicationType.MYOCARDIAL_BRIDGE
            ) {
                val phases = adjudicatedTemporal.cardiacPhaseByFrame.values.toSet()
                if (CardiacPhase.SYSTOLE !in phases || CardiacPhase.DIASTOLE !in phases ||
                    !adjudicatedTemporal.systolicCompressionEvidence ||
                    !adjudicatedTemporal.diastolicReleaseEvidence
                ) issues += "Positive myocardial-bridge adjudication requires systolic/diastolic phases and compression/release evidence."
            }
            if (labelsForAdjudication(case.assessments).size < 2) {
                issues += "Adjudication is only valid when initial reviewers disagree."
            }
        }

        if (issues.isNotEmpty()) {
            return ComplicationAnnotationValidation(
                consensus = ComplicationAnnotationConsensus.INVALID,
                issues = issues.distinct()
            )
        }

        val labels = case.assessments.map { it.label }.toSet()
        val adjudicatedConsensus = case.adjudication?.let { adjudication ->
            when (adjudication.finalLabel) {
                ComplicationAnnotationLabel.PRESENT -> ComplicationAnnotationConsensus.ADJUDICATED_PRESENT
                ComplicationAnnotationLabel.ABSENT -> ComplicationAnnotationConsensus.ADJUDICATED_ABSENT
                ComplicationAnnotationLabel.INDETERMINATE -> ComplicationAnnotationConsensus.ADJUDICATED_INDETERMINATE
            }
        }
        val consensus = when {
            adjudicatedConsensus != null -> adjudicatedConsensus
            case.assessments.size < 2 -> ComplicationAnnotationConsensus.NEEDS_SECOND_REVIEW
            labels.size > 1 -> ComplicationAnnotationConsensus.ADJUDICATION_REQUIRED
            labels.single() == ComplicationAnnotationLabel.PRESENT ->
                ComplicationAnnotationConsensus.CONSENSUS_CONFIRMED_PRESENT
            labels.single() == ComplicationAnnotationLabel.ABSENT ->
                ComplicationAnnotationConsensus.CONSENSUS_CONFIRMED_ABSENT
            else -> ComplicationAnnotationConsensus.INDETERMINATE
        }
        return ComplicationAnnotationValidation(
            consensus = consensus,
            issues = emptyList()
        )
    }
}

/**
 * A manifest-level guard: the same pseudonymous subject must never occur in
 * more than one of TRAIN, VALIDATION, or TEST. EXCLUDED records are not used
 * for training or evaluation and may coexist with a retained split record.
 */
private fun labelsForAdjudication(
    assessments: List<ComplicationExpertAssessment>
): Set<ComplicationAnnotationLabel> = assessments.map { it.label }.toSet()

object ComplicationDatasetSplitValidator {
    fun validate(cases: List<ComplicationDatasetCase>): List<String> {
        val issues = mutableListOf<String>()
        if (cases.map { it.caseKey }.distinct().size != cases.size) {
            issues += "Case keys must be unique across the dataset manifest."
        }
        val leakage = cases
            .filter { it.split != ComplicationDatasetSplit.EXCLUDED }
            .groupBy { it.subjectGroupKey }
            .filterValues { group ->
                group.map { it.split }.distinct().size > 1
            }
        if (leakage.isNotEmpty()) {
            issues += "Patient-level split leakage detected for one or more subject-group keys."
        }
        return issues
    }
}
