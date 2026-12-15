package com.coronaryai.imaging

/**
 * Research-only contract for a reconstructed coronary-vessel longitudinal profile.
 *
 * Multi-view angiography may support a calibrated 3D centerline and an estimated
 * equivalent lumen diameter. It does NOT reveal the true transverse lumen contour,
 * plaque composition, or calcium arc. Those fields are accepted only when supported
 * by an explicitly identified IVUS/OCT source.
 */
enum class CrossSectionEvidenceKind {
    MULTIVIEW_ANGIOGRAPHY_ESTIMATE,
    IVUS_MEASURED,
    OCT_MEASURED
}

enum class CrossSectionProfileStatus {
    ACCEPTED_FOR_RESEARCH_VISUALIZATION,
    REJECTED
}

data class CrossSectionStation(
    /** Distance along the reconstructed centerline, in millimetres. */
    val distanceAlongCenterlineMm: Double,
    /** Equivalent lumen diameter estimated from angiographic projections, in mm. */
    val equivalentLumenDiameterMm: Double?,
    /** True transverse contour points in millimetres, relative to the cross-section plane. */
    val measuredContourMm: List<Pair<Double, Double>>?,
    /** Calcium arc is permitted only with IVUS/OCT evidence, in degrees. */
    val calciumArcDegrees: Double?,
    val confidence: Double
)

/** Immutable provenance required before any profile can be visualized. */
data class CrossSectionProfileProvenance(
    val profileId: String,
    val sourceStudyId: String,
    val reconstructionModelId: String,
    val reconstructionModelRevision: String,
    val calibrationId: String,
    val sourceViewIds: List<String>,
    val evidenceKind: CrossSectionEvidenceKind
)

data class CrossSectionProfile(
    val provenance: CrossSectionProfileProvenance,
    val stations: List<CrossSectionStation>,
    val researchOnly: Boolean = true,
    val clinicalInterpretationAllowed: Boolean = false
) {
    init {
        require(researchOnly)
        require(!clinicalInterpretationAllowed)
    }

    val stationCount: Int get() = stations.size
    val hasMeasuredTransverseContours: Boolean
        get() = provenance.evidenceKind == CrossSectionEvidenceKind.IVUS_MEASURED ||
            provenance.evidenceKind == CrossSectionEvidenceKind.OCT_MEASURED
}

sealed class CrossSectionProfileValidation {
    data class Accepted(val profile: CrossSectionProfile) : CrossSectionProfileValidation()
    data class Rejected(val reason: String) : CrossSectionProfileValidation()
}

/**
 * Fail-closed validation for a longitudinal series of vessel cross-sections.
 *
 * This validator does not reconstruct 3D geometry. It validates output from a future
 * calibrated reconstruction/IVUS/OCT pipeline and prevents angiographic projections
 * from being mislabeled as measured transverse contours or calcium morphology.
 */
object CrossSectionProfileValidator {
    fun validate(
        provenance: CrossSectionProfileProvenance,
        stations: List<CrossSectionStation>,
        minimumStations: Int = 3
    ): CrossSectionProfileValidation {
        fun reject(reason: String) = CrossSectionProfileValidation.Rejected(reason)

        if (provenance.profileId.isBlank() || provenance.sourceStudyId.isBlank() ||
            provenance.reconstructionModelId.isBlank() ||
            provenance.reconstructionModelRevision.isBlank() ||
            provenance.calibrationId.isBlank()
        ) return reject("Profile, study, model, immutable revision, and calibration identifiers are required")

        val views = provenance.sourceViewIds
        if (views.size < 2 || views.any { it.isBlank() } || views.distinct().size != views.size) {
            return reject("At least two distinct, identified source views are required")
        }
        if (minimumStations < 2 || stations.size < minimumStations) {
            return reject("Insufficient longitudinal stations for a profile")
        }
        if (stations.any { !it.distanceAlongCenterlineMm.isFinite() || it.distanceAlongCenterlineMm < 0.0 }) {
            return reject("Centerline distances must be finite and non-negative")
        }
        if (stations.zipWithNext().any { (a, b) ->
                b.distanceAlongCenterlineMm <= a.distanceAlongCenterlineMm
            }
        ) return reject("Stations must be strictly ordered along the centerline")

        if (stations.any { !it.confidence.isFinite() || it.confidence !in 0.0..1.0 }) {
            return reject("Station confidence must be finite and within [0,1]")
        }
        if (stations.any { diameter ->
                diameter.equivalentLumenDiameterMm?.let { !it.isFinite() || it <= 0.0 } ?: false
            }
        ) return reject("Equivalent lumen diameters must be finite and positive when present")

        val hasAngiographicEvidence =
            provenance.evidenceKind == CrossSectionEvidenceKind.MULTIVIEW_ANGIOGRAPHY_ESTIMATE
        if (hasAngiographicEvidence) {
            if (stations.any { it.measuredContourMm != null || it.calciumArcDegrees != null }) {
                return reject("Angiography cannot supply measured transverse contours or calcium arc")
            }
            if (stations.any { it.equivalentLumenDiameterMm == null }) {
                return reject("Angiographic profile requires an explicitly estimated equivalent lumen diameter at every station")
            }
        } else {
            if (stations.any { station ->
                    val contour = station.measuredContourMm
                    contour == null || contour.size < 8 ||
                        contour.any { (x, y) -> !x.isFinite() || !y.isFinite() } ||
                        station.equivalentLumenDiameterMm == null
                }
            ) return reject("IVUS/OCT profiles require a finite measured contour and equivalent diameter at every station")
        }

        if (stations.any { station ->
                station.calciumArcDegrees?.let { !it.isFinite() || it !in 0.0..360.0 } ?: false
            }
        ) return reject("Calcium arc must be within [0,360] degrees")

        return CrossSectionProfileValidation.Accepted(
            CrossSectionProfile(
                provenance = provenance.copy(sourceViewIds = views.toList()),
                stations = stations.map { station ->
                    station.copy(measuredContourMm = station.measuredContourMm?.toList())
                }
            )
        )
    }
}
