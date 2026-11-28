package com.coronaryai.domain

import org.junit.Assert.assertTrue
import org.junit.Test

class CaseReportDraftTest {
    @Test fun reportClearlyMarksItselfAsDraft() {
        val report = CaseReportDraft("LOCAL-1", "2026-11-28", "", emptyList(), emptyList(), listOf("Review suspected dissection")).toPlainText()
        assertTrue(report.contains("DRAFT ONLY"))
        assertTrue(report.contains("Review suspected dissection"))
    }
}
