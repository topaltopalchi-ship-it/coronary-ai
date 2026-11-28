package com.coronaryai.domain

/**
 * Normalized case context supplied to a future evidence-curated decision-support module.
 * This model deliberately does not calculate or rank treatment strategies.
 */
data class DecisionSupportContext(
    val presentation: String? = null,
    val diabetes: Boolean? = null,
    val kidneyFunctionKnown: Boolean = false,
    val ejectionFractionKnown: Boolean = false,
    val hemodynamicStatusKnown: Boolean = false,
    val coronaryAnatomyReviewed: Boolean = false,
    val suspectedDissection: Boolean = false,
    val suspectedScad: Boolean = false,
    val suspectedThrombus: Boolean = false
)

data class ContextReadiness(
    val missingItems: List<String>,
    val safetyFlagsForClinicianReview: List<String>
) {
    val readyForEvidenceReview: Boolean get() = missingItems.isEmpty()
}

object DecisionSupportReadiness {
    fun assess(context: DecisionSupportContext): ContextReadiness {
        val missing = buildList {
            if (context.presentation.isNullOrBlank()) add("Clinical presentation")
            if (!context.kidneyFunctionKnown) add("Renal function")
            if (!context.ejectionFractionKnown) add("Left ventricular function / EF")
            if (!context.hemodynamicStatusKnown) add("Hemodynamic status")
            if (!context.coronaryAnatomyReviewed) add("Clinician-reviewed coronary anatomy")
        }
        val flags = buildList {
            if (context.suspectedDissection) add("Suspected dissection: urgent clinician image review required")
            if (context.suspectedScad) add("Possible SCAD: distinguish from catheter-induced dissection and other mimics")
            if (context.suspectedThrombus) add("Possible thrombus: confirm on appropriate views")
        }
        return ContextReadiness(missing, flags)
    }
}
