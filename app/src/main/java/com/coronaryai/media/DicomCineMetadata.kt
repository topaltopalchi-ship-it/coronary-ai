package com.coronaryai.media

/**
 * Metadata contract for a decoded DICOM XA/Cine object.
 *
 * This class stores source metadata only. Pixel spacing is not, by itself,
 * proof of a valid coronary QCA calibration. No clinical measurements are
 * calculated here.
 */
data class DicomCineMetadata(
    val transferSyntaxUid: String,
    val numberOfFrames: Int,
    val rows: Int,
    val columns: Int,
    val samplesPerPixel: Int?,
    val photometricInterpretation: String?,
    val bitsAllocated: Int?,
    val bitsStored: Int?,
    val pixelRepresentation: Int?,
    val frameTimeMs: Double?,
    val frameTimeVectorMs: List<Double>,
    val frameIncrementPointer: List<Int>,
    val pixelSpacingRowMm: Double?,
    val pixelSpacingColumnMm: Double?,
    val primaryAngleDegrees: Double?,
    val secondaryAngleDegrees: Double?,
    val acquisitionDateTime: String?,
    val warnings: List<String> = emptyList(),
    val windowCenters: List<Double> = emptyList(),
    val windowWidths: List<Double> = emptyList(),
    val rescaleIntercept: Double = 0.0,
    val rescaleSlope: Double = 1.0,
    val voiLutFunction: String = "LINEAR",
    val voiLutSequencePresent: Boolean = false,
    val modalityLutSequencePresent: Boolean = false
) {
    /**
     * Returns the source-relative timestamp for a zero-based Cine frame index.
     * Frame Time Vector entries are treated as successive frame intervals (first entry zero);
     * constant Frame Time is used only when no vector is present. Null means timing is absent
     * or cannot be represented safely. This is acquisition timing metadata, not physiology.
     */
    fun frameTimestampMillis(frameIndex: Int): Long? {
        if (frameIndex !in 0 until numberOfFrames) return null
        val elapsed = if (frameTimeVectorMs.isNotEmpty()) {
            if (frameTimeVectorMs.size != numberOfFrames ||
                frameTimeVectorMs.any { !it.isFinite() || it < 0.0 } ||
                frameTimeVectorMs.firstOrNull() != 0.0
            ) return null
            frameTimeVectorMs.take(frameIndex + 1).sum()
        } else {
            val interval = frameTimeMs ?: return null
            if (!interval.isFinite() || interval < 0.0) return null
            interval * frameIndex
        }
        if (!elapsed.isFinite() || elapsed < 0.0 || elapsed > Long.MAX_VALUE.toDouble()) return null
        return elapsed.toLong()
    }

    fun validate(): Validation {
        val issues = mutableListOf<String>()
        if (transferSyntaxUid.isBlank()) issues += "Transfer Syntax UID is missing."
        if (numberOfFrames < 1) issues += "Number of Frames must be at least one."
        if (rows < 1 || columns < 1) issues += "Rows and Columns must be positive."
        if (samplesPerPixel != null && samplesPerPixel < 1) issues += "Samples per Pixel is invalid."
        if (bitsAllocated != null && bitsAllocated !in setOf(1, 8, 16, 32, 64)) {
            issues += "Bits Allocated is outside the supported metadata values."
        }
        if (bitsStored != null && bitsAllocated != null &&
            (bitsStored < 1 || bitsStored > bitsAllocated)
        ) issues += "Bits Stored is inconsistent with Bits Allocated."
        if (pixelRepresentation != null && pixelRepresentation !in 0..1) {
            issues += "Pixel Representation must be 0 or 1."
        }
        if (frameTimeMs != null &&
            (!frameTimeMs.isFinite() || frameTimeMs < 0.0 || (numberOfFrames > 1 && frameTimeMs == 0.0))
        ) {
            issues += "Frame Time must be non-negative and non-zero for multi-frame data."
        }
        if (frameTimeVectorMs.isNotEmpty()) {
            if (frameTimeVectorMs.size != numberOfFrames) {
                issues += "Frame Time Vector length does not match Number of Frames."
            }
            if (frameTimeVectorMs.any { !it.isFinite() || it < 0.0 }) {
                issues += "Frame Time Vector contains an invalid interval."
            }
            if (frameTimeVectorMs.firstOrNull() != 0.0) {
                issues += "The first Frame Time Vector value must be zero."
            }
        }
        if ((pixelSpacingRowMm == null) != (pixelSpacingColumnMm == null)) {
            issues += "Pixel Spacing must contain both row and column values."
        }
        if (pixelSpacingRowMm != null &&
            (!pixelSpacingRowMm.isFinite() || pixelSpacingRowMm <= 0.0)
        ) issues += "Pixel Spacing row value is invalid."
        if (pixelSpacingColumnMm != null &&
            (!pixelSpacingColumnMm.isFinite() || pixelSpacingColumnMm <= 0.0)
        ) issues += "Pixel Spacing column value is invalid."
        if (primaryAngleDegrees != null && !primaryAngleDegrees.isFinite()) {
            issues += "Primary angle is not finite."
        }
        if (windowCenters.any { !it.isFinite() }) issues += "Window Center contains a non-finite value."
        if (windowWidths.any { !it.isFinite() || it <= 0.0 }) issues += "Window Width contains an invalid value."
        if (windowCenters.isNotEmpty() != windowWidths.isNotEmpty() || (windowCenters.isNotEmpty() && windowCenters.size != windowWidths.size)) issues += "Window Center and Window Width values must be paired."
        if (!rescaleIntercept.isFinite()) issues += "Rescale Intercept is invalid."
        if (!rescaleSlope.isFinite() || rescaleSlope == 0.0) issues += "Rescale Slope is invalid."
        if (voiLutFunction !in setOf("LINEAR", "LINEAR_EXACT", "SIGMOID")) issues += "Unsupported VOI LUT Function."
        if (secondaryAngleDegrees != null && !secondaryAngleDegrees.isFinite()) {
            issues += "Secondary angle is not finite."
        }
        return Validation(issues.isEmpty(), issues + warnings)
    }

    data class Validation(
        val structurallyValid: Boolean,
        val warnings: List<String>
    )
}
