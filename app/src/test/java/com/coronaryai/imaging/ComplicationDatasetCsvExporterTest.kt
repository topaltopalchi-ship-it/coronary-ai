package com.coronaryai.imaging

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ComplicationDatasetCsvExporterTest {

    @Test
    fun exportsPythonValidatorCompatibleRowsAndRepeatsAdjudication() {
        val csv = ComplicationDatasetCsvExporter.export(listOf(sampleCase()))
        val rows = parseCsv(csv)

        assertEquals(3, rows.size)
        assertEquals(ComplicationDatasetCsvExporter.header, rows.first())
        val header = rows.first()
        val caseColumn = header.indexOf("case_id")
        val splitColumn = header.indexOf("split")
        val reviewerColumn = header.indexOf("reviewer_id")
        val adjudicationColumn = header.indexOf("adjudication_json")
        assertEquals("case,train", rows[1][caseColumn])
        assertEquals("train", rows[1][splitColumn])
        assertEquals("expert-a", rows[1][reviewerColumn])
        assertEquals("expert-b", rows[2][reviewerColumn])
        assertEquals(rows[1][adjudicationColumn], rows[2][adjudicationColumn])

        val adjudication = JSONObject(rows[1][adjudicationColumn])
        assertEquals("expert-c", adjudication.getString("adjudicator_id"))
        assertEquals("present", adjudication.getString("final_label"))
        assertTrue(adjudication.getJSONArray("evidence_boxes").length() > 0)
        assertTrue(
            adjudication.getJSONObject("temporal_evidence")
                .getBoolean("extravascular_contrast_evidence")
        )
    }

    @Test
    fun exportsValidationSplitUsingPythonValToken() {
        val csv = ComplicationDatasetCsvExporter.export(
            listOf(sampleCase(caseKey = "validation-case", split = ComplicationDatasetSplit.VALIDATION))
        )
        val rows = parseCsv(csv)
        val splitColumn = rows.first().indexOf("split")
        assertEquals("val", rows[1][splitColumn])
    }

    @Test
    fun rejectsInvalidCasesAndPatientSplitLeakage() {
        val invalid = sampleCase().copy(deidentified = false)
        val invalidFailure = runCatching { ComplicationDatasetCsvExporter.export(listOf(invalid)) }
        assertTrue(invalidFailure.isFailure)

        val train = sampleCase(caseKey = "train-case", split = ComplicationDatasetSplit.TRAIN)
        val test = sampleCase(caseKey = "test-case", split = ComplicationDatasetSplit.TEST)
        val leakageFailure = runCatching {
            ComplicationDatasetCsvExporter.export(listOf(train, test))
        }
        assertTrue(leakageFailure.isFailure)
    }

    @Test
    fun refusesEmptyDataset() {
        val failure = runCatching { ComplicationDatasetCsvExporter.export(emptyList()) }
        assertTrue(failure.isFailure)
    }

    private fun sampleCase(
        caseKey: String = "case,train",
        split: ComplicationDatasetSplit = ComplicationDatasetSplit.TRAIN
    ) = ComplicationDatasetCase(
        caseKey = caseKey,
        subjectGroupKey = "pseudonymous-patient-01",
        sourceKey = "source-001",
        sourceSha256 = "a".repeat(64),
        sourceMode = ComplicationInputMode.CINE_SEQUENCE,
        viewIdentifier = "LAO-CRA",
        vesselSegmentId = "RCA-2",
        complicationType = CoronaryComplicationType.PERFORATION,
        split = split,
        sourceFrameIndices = listOf(10, 11),
        deidentified = true,
        governanceApprovalReference = "IRB_APPROVAL_2026_01",
        assessments = listOf(
            ComplicationExpertAssessment(
                reviewerKey = "expert-a",
                discipline = ComplicationReviewerDiscipline.INTERVENTIONAL_CARDIOLOGY,
                label = ComplicationAnnotationLabel.PRESENT,
                reviewedAtEpochMillis = 1_700_000_000_000,
                evidenceBoxes = listOf(
                    NormalizedEvidenceBox(10, 0.1, 0.2, 0.4, 0.5)
                ),
                temporalEvidence = ComplicationTemporalEvidence(
                    cardiacPhaseByFrame = mapOf(10 to CardiacPhase.SYSTOLE, 11 to CardiacPhase.DIASTOLE),
                    extravascularContrastEvidence = true
                ),
                rationaleCode = "VISIBLE_FINDING"
            ),
            ComplicationExpertAssessment(
                reviewerKey = "expert-b",
                discipline = ComplicationReviewerDiscipline.CARDIAC_IMAGING,
                label = ComplicationAnnotationLabel.ABSENT,
                reviewedAtEpochMillis = 1_700_000_001_000,
                rationaleCode = "NO_VISIBLE_FINDING"
            )
        ),
        adjudication = ComplicationAdjudication(
            adjudicatorKey = "expert-c",
            finalLabel = ComplicationAnnotationLabel.PRESENT,
            reviewedAtEpochMillis = 1_700_000_002_000,
            evidenceBoxes = listOf(
                NormalizedEvidenceBox(10, 0.12, 0.22, 0.42, 0.52)
            ),
            temporalEvidence = ComplicationTemporalEvidence(
                cardiacPhaseByFrame = mapOf(10 to CardiacPhase.SYSTOLE, 11 to CardiacPhase.DIASTOLE),
                extravascularContrastEvidence = true
            ),
            rationaleCode = "ADJUDICATED_FINDING"
        )
    )

    /** Small RFC-4180-style parser used only to assert CSV quoting and field boundaries. */
    private fun parseCsv(csv: String): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val field = StringBuilder()
        var quoted = false
        var index = 0

        while (index < csv.length) {
            val char = csv[index]
            when {
                char == '"' && quoted && index + 1 < csv.length && csv[index + 1] == '"' -> {
                    field.append('"')
                    index++
                }
                char == '"' -> quoted = !quoted
                char == ',' && !quoted -> {
                    row += field.toString()
                    field.setLength(0)
                }
                char == '\r' && !quoted -> {
                    row += field.toString()
                    field.setLength(0)
                    rows += row
                    row = mutableListOf()
                    if (index + 1 < csv.length && csv[index + 1] == '\n') index++
                }
                else -> field.append(char)
            }
            index++
        }
        if (field.isNotEmpty() || row.isNotEmpty()) {
            row += field.toString()
            rows += row
        }
        return rows
    }
}
