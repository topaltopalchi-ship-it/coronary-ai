package com.coronaryai.syntax

/**
 * Clinician-entered inputs for the ORIGINAL SYNTAX Score II model.
 * Input contract only: this is not a score calculator and is not SYNTAX Score 2020.
 */
enum class SyntaxIIClinicalSex { FEMALE, MALE }

data class SyntaxScoreIIInput(
    val anatomicalSyntaxScore: Double,
    val ageYears: Int,
    val sex: SyntaxIIClinicalSex,
    val creatinineClearanceMlMin: Double,
    val leftVentricularEjectionFractionPercent: Double,
    val leftMainDisease: Boolean,
    val peripheralVascularDisease: Boolean,
    val chronicObstructivePulmonaryDisease: Boolean,
    val clinicalInputsConfirmedBySpecialist: Boolean = false,
    val anatomicalScoreConfirmedBySpecialist: Boolean = false
) {
    init {
        require(anatomicalSyntaxScore.isFinite() && anatomicalSyntaxScore >= 0.0)
        require(ageYears in 18..110)
        require(creatinineClearanceMlMin.isFinite() &&
            creatinineClearanceMlMin > 0.0 && creatinineClearanceMlMin <= 200.0)
        require(leftVentricularEjectionFractionPercent.isFinite() &&
            leftVentricularEjectionFractionPercent in 0.0..100.0)
    }

    val readyForValidatedScoreIIEngine: Boolean
        get() = clinicalInputsConfirmedBySpecialist && anatomicalScoreConfirmedBySpecialist

    val modelIdentifier: String
        get() = "ORIGINAL_SYNTAX_SCORE_II"

    /** Numerical scoring remains disabled until a verified coefficient engine exists. */
    val calculationAvailable: Boolean
        get() = false
}
