package com.coronaryai.syntax

/**
 * Typed interview foundation for the bilingual, hybrid SYNTAX assistant.
 *
 * This file deliberately does NOT calculate either score. The scoring engine
 * must wait until the complete rules, segment weights, licensing, and
 * authoritative reference test cases have been verified.
 */
enum class InterviewLanguage { PERSIAN, ENGLISH }
enum class RequestedScore { ANATOMICAL_I, CLINICAL_II, BOTH }
enum class CoronaryDominance { RIGHT, LEFT }
enum class Sex { FEMALE, MALE }
enum class YesNoUnknown { YES, NO, UNKNOWN }

enum class SideBranchCategory {
    NONE,
    SMALLER_THAN_1_5_MM,
    AT_LEAST_1_5_MM,
    BOTH_SMALL_AND_LARGE,
    UNKNOWN
}

data class ClinicalProfile(
    val ageYears: Int? = null,
    val sex: Sex? = null,
    val creatinineClearanceMlMin: Double? = null,
    val lvefPercent: Double? = null,
    val unprotectedLeftMainDisease: YesNoUnknown = YesNoUnknown.UNKNOWN,
    val peripheralVascularDisease: YesNoUnknown = YesNoUnknown.UNKNOWN,
    val copd: YesNoUnknown = YesNoUnknown.UNKNOWN
)

data class LesionFeatures(
    val totalOcclusion: YesNoUnknown = YesNoUnknown.UNKNOWN,
    val occlusionAgeOverThreeMonths: YesNoUnknown = YesNoUnknown.UNKNOWN,
    val bluntStump: YesNoUnknown = YesNoUnknown.UNKNOWN,
    val bridgingCollaterals: YesNoUnknown = YesNoUnknown.UNKNOWN,
    val firstDistalSegmentBeyondOcclusionId: String? = null,
    val nonVisualizedSegmentsBeforeFirstVisibleDistalSegment: Int? = null,
    val sideBranchCategory: SideBranchCategory = SideBranchCategory.UNKNOWN,
    val trifurcation: YesNoUnknown = YesNoUnknown.UNKNOWN,
    val trifurcationDiseasedSegmentCount: Int? = null,
    val bifurcation: YesNoUnknown = YesNoUnknown.UNKNOWN,
    val medinaClassification: String? = null,
    val bifurcationAngleBelow70Degrees: YesNoUnknown = YesNoUnknown.UNKNOWN,
    val aortoOstial: YesNoUnknown = YesNoUnknown.UNKNOWN,
    val severeTortuosity: YesNoUnknown = YesNoUnknown.UNKNOWN,
    val lesionLengthOver20Mm: YesNoUnknown = YesNoUnknown.UNKNOWN,
    val heavyCalcification: YesNoUnknown = YesNoUnknown.UNKNOWN,
    val thrombus: YesNoUnknown = YesNoUnknown.UNKNOWN,
    val diffuseDiseaseSmallVesselSegmentCount: Int? = null
)

data class CoronaryLesion(
    val index: Int,
    val involvedSegmentIds: Set<String> = emptySet(),
    val stenosisPercent: Int? = null,
    val referenceVesselDiameterMm: Double? = null,
    val features: LesionFeatures = LesionFeatures()
) {
    /**
     * Eligibility flag only; it is not a score.
     * The published anatomical definition uses >50% stenosis in a vessel
     * >1.5 mm. Boundary cases must be checked against the adopted official
     * calculator/tutorial before clinical release.
     */
    fun meetsPublishedAnatomicalEligibility(): Boolean {
        val stenosis = stenosisPercent ?: return false
        val vesselDiameter = referenceVesselDiameterMm ?: return false
        return stenosis > 50 && vesselDiameter > 1.5
    }
}

data class SyntaxInterviewDraft(
    val language: InterviewLanguage = InterviewLanguage.PERSIAN,
    val requestedScore: RequestedScore = RequestedScore.BOTH,
    val dominance: CoronaryDominance? = null,
    val lesions: List<CoronaryLesion> = emptyList(),
    val clinicalProfile: ClinicalProfile = ClinicalProfile(),
    val clinicianConfirmed: Boolean = false
)

enum class QuestionId {
    DOMINANCE,
    LESION_COUNT,
    LESION_SEGMENTS,
    LESION_STENOSIS,
    VESSEL_DIAMETER,
    TOTAL_OCCLUSION,
    OCCLUSION_AGE,
    BLUNT_STUMP,
    BRIDGING_COLLATERALS,
    FIRST_DISTAL_SEGMENT_VISIBLE,
    NON_VISUALIZED_SEGMENTS,
    SIDE_BRANCH_CATEGORY,
    TRIFURCATION,
    TRIFURCATION_SEGMENT_COUNT,
    BIFURCATION,
    MEDINA_CLASSIFICATION,
    BIFURCATION_ANGLE,
    AORTO_OSTIAL,
    SEVERE_TORTUOSITY,
    LESION_LENGTH,
    HEAVY_CALCIFICATION,
    THROMBUS,
    DIFFUSE_DISEASE_SEGMENT_COUNT,
    AGE,
    SEX,
    CREATININE_CLEARANCE,
    LVEF,
    UNPROTECTED_LEFT_MAIN,
    PERIPHERAL_VASCULAR_DISEASE,
    COPD,
    FINAL_REVIEW
}

data class BilingualPrompt(
    val id: QuestionId,
    val persian: String,
    val english: String,
    val requiredForScoreI: Boolean,
    val requiredForScoreII: Boolean
)

object SyntaxPromptCatalog {
    val patientLevel = listOf(
        BilingualPrompt(
            QuestionId.DOMINANCE,
            "غالب بودن عروق کرونری راست است یا چپ؟",
            "Is the coronary circulation right-dominant or left-dominant?",
            true, true
        ),
        BilingualPrompt(
            QuestionId.AGE,
            "سن بیمار چند سال است؟",
            "What is the patient's age in years?",
            false, true
        ),
        BilingualPrompt(
            QuestionId.SEX,
            "جنس بیمار چیست؟",
            "What is the patient's sex?",
            false, true
        ),
        BilingualPrompt(
            QuestionId.CREATININE_CLEARANCE,
            "کلیرانس کراتینین بیمار چند میلی‌لیتر در دقیقه است؟",
            "What is the patient's creatinine clearance in mL/min?",
            false, true
        ),
        BilingualPrompt(
            QuestionId.LVEF,
            "درصد کسر جهشی بطن چپ یا LVEF چقدر است؟",
            "What is the left ventricular ejection fraction, in percent?",
            false, true
        ),
        BilingualPrompt(
            QuestionId.UNPROTECTED_LEFT_MAIN,
            "آیا بیماری تنه اصلی چپ محافظت‌نشده وجود دارد؟",
            "Is unprotected left main coronary disease present?",
            false, true
        ),
        BilingualPrompt(
            QuestionId.PERIPHERAL_VASCULAR_DISEASE,
            "آیا بیمار بیماری عروق محیطی دارد؟",
            "Does the patient have peripheral vascular disease?",
            false, true
        ),
        BilingualPrompt(
            QuestionId.COPD,
            "آیا بیمار مبتلا به بیماری مزمن انسدادی ریه یا COPD است؟",
            "Does the patient have chronic obstructive pulmonary disease, COPD?",
            false, true
        )
    )
}

/**
 * Conservative normalization only. It maps explicit spoken variants to
 * canonical labels; it never infers an unspoken clinical finding.
 */
object MedicalTermNormalizer {
    private val aliases = mapOf(
        "right dominance" to "RIGHT",
        "right dominant" to "RIGHT",
        "راست غالب" to "RIGHT",
        "غالب راست" to "RIGHT",
        "left dominance" to "LEFT",
        "left dominant" to "LEFT",
        "چپ غالب" to "LEFT",
        "غالب چپ" to "LEFT",
        "yes" to "YES",
        "بله" to "YES",
        "no" to "NO",
        "خیر" to "NO",
        "نه" to "NO"
    )

    fun normalize(spokenText: String): String? =
        aliases[spokenText.trim().lowercase()]
}
