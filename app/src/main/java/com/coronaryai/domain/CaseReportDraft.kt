package com.coronaryai.domain

data class CaseReportDraft(
    val caseCode: String,
    val createdAt: String,
    val clinicalSummary: String,
    val vesselFindings: List<String>,
    val procedureActions: List<String>,
    val unresolvedItems: List<String>
) {
    fun toPlainText(): String = buildString {
        appendLine("CORONARY AI - PROCEDURE REPORT DRAFT")
        appendLine("Case: $caseCode")
        appendLine("Date: $createdAt")
        appendLine()
        appendLine("CLINICAL CONTEXT")
        appendLine(clinicalSummary.ifBlank { "Not entered" })
        appendLine()
        appendLine("CORONARY FINDINGS")
        if (vesselFindings.isEmpty()) appendLine("No findings entered")
        vesselFindings.forEach { appendLine("- $it") }
        appendLine()
        appendLine("PROCEDURE ACTIONS")
        if (procedureActions.isEmpty()) appendLine("No actions entered")
        procedureActions.forEach { appendLine("- $it") }
        appendLine()
        appendLine("ITEMS REQUIRING REVIEW")
        if (unresolvedItems.isEmpty()) appendLine("None recorded")
        unresolvedItems.forEach { appendLine("- $it") }
        appendLine()
        appendLine("DRAFT ONLY - Must be checked and signed by the responsible clinician.")
    }
}
