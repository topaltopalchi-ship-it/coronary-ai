package com.coronaryai.imaging

import org.json.JSONArray
import org.json.JSONObject

/**
 * Exports expert-reviewed, de-identified annotation metadata to the CSV
 * contract consumed by training/validate_complication_dataset.py.
 *
 * No source image bytes, DICOM headers, free-text notes, or direct identifiers
 * are exported. Callers remain responsible for supplying pseudonymous keys.
 */
object ComplicationDatasetCsvExporter {
    val header: List<String> = listOf(
        "case_id",
        "patient_group_id",
        "split",
        "source_id",
        "source_sha256",
        "source_mode",
        "view_id",
        "vessel_segment_id",
        "complication_type",
        "frame_indices",
        "reviewer_id",
        "reviewer_discipline",
        "label",
        "temporal_evidence_json",
        "reviewed_at_epoch_ms",
        "evidence_boxes_json",
        "rationale_code",
        "deidentified",
        "governance_reference",
        "adjudication_json"
    )

    /**
     * Returns UTF-8-ready CSV text with CRLF row endings.
     * Invalid cases or patient-level split leakage fail closed.
     */
    fun export(cases: List<ComplicationDatasetCase>): String {
        require(cases.isNotEmpty()) { "At least one dataset case is required." }

        val splitIssues = ComplicationDatasetSplitValidator.validate(cases)
        require(splitIssues.isEmpty()) { splitIssues.joinToString(" ") }

        cases.forEach { case ->
            val validation = ComplicationDatasetAnnotationValidator.validate(case)
            require(validation.issues.isEmpty()) {
                "Case ${case.caseKey}: ${validation.issues.joinToString(" ")}"
            }
        }

        val rows = mutableListOf(header)
        cases.sortedBy { it.caseKey }.forEach { case ->
            val adjudicationJson = case.adjudication?.let(::serializeAdjudication).orEmpty()
            case.assessments.sortedBy { it.reviewerKey }.forEach { assessment ->
                rows += listOf(
                    case.caseKey,
                    case.subjectGroupKey,
                    splitValue(case.split),
                    case.sourceKey,
                    case.sourceSha256,
                    sourceModeValue(case.sourceMode),
                    case.viewIdentifier,
                    case.vesselSegmentId,
                    case.complicationType.name.lowercase(),
                    case.sourceFrameIndices.sorted().joinToString(";"),
                    assessment.reviewerKey,
                    assessment.discipline.name.lowercase(),
                    assessment.label.name.lowercase(),
                    serializeTemporalEvidence(assessment.temporalEvidence),
                    assessment.reviewedAtEpochMillis.toString(),
                    serializeEvidenceBoxes(assessment.evidenceBoxes),
                    assessment.rationaleCode,
                    "true",
                    case.governanceApprovalReference,
                    adjudicationJson
                )
            }
        }

        return rows.joinToString(separator = "\r\n") { row ->
            row.joinToString(separator = ",") { csvField(it) }
        } + "\r\n"
    }

    private fun splitValue(value: ComplicationDatasetSplit): String = when (value) {
        ComplicationDatasetSplit.TRAIN -> "train"
        ComplicationDatasetSplit.VALIDATION -> "val"
        ComplicationDatasetSplit.TEST -> "test"
        ComplicationDatasetSplit.EXCLUDED -> "excluded"
    }

    private fun sourceModeValue(value: ComplicationInputMode): String =
        when (value) {
            ComplicationInputMode.STILL_IMAGE -> "still_image"
            ComplicationInputMode.CINE_SEQUENCE -> "cine_sequence"
        }

    private fun serializeAdjudication(value: ComplicationAdjudication): String =
        JSONObject()
            .put("adjudicator_id", value.adjudicatorKey)
            .put("final_label", value.finalLabel.name.lowercase())
            .put("reviewed_at_epoch_ms", value.reviewedAtEpochMillis)
            .put("rationale_code", value.rationaleCode)
            .put("evidence_boxes", JSONArray(serializeEvidenceBoxes(value.evidenceBoxes)))
            .put("temporal_evidence", JSONObject(serializeTemporalEvidence(value.temporalEvidence)))
            .toString()

    private fun serializeTemporalEvidence(value: ComplicationTemporalEvidence): String {
        val phases = JSONObject()
        value.cardiacPhaseByFrame.toSortedMap().forEach { (frame, phase) ->
            phases.put(frame.toString(), phase.name.lowercase())
        }
        return JSONObject()
            .put("phase_by_frame", phases)
            .put("extravascular_contrast_evidence", value.extravascularContrastEvidence)
            .put("systolic_compression_evidence", value.systolicCompressionEvidence)
            .put("diastolic_release_evidence", value.diastolicReleaseEvidence)
            .toString()
    }

    private fun serializeEvidenceBoxes(value: List<NormalizedEvidenceBox>): String {
        val boxes = JSONArray()
        value.sortedWith(compareBy<NormalizedEvidenceBox> { it.frameIndex }.thenBy { it.yMin }.thenBy { it.xMin })
            .forEach { box ->
                boxes.put(
                    JSONObject()
                        .put("frame_index", box.frameIndex)
                        .put("x_min", box.xMin)
                        .put("y_min", box.yMin)
                        .put("x_max", box.xMax)
                        .put("y_max", box.yMax)
                )
            }
        return boxes.toString()
    }

    private fun csvField(value: String): String {
        val escaped = value.replace("\"", "\"\"")
        return if (value.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) {
            "\"$escaped\""
        } else {
            escaped
        }
    }
}
