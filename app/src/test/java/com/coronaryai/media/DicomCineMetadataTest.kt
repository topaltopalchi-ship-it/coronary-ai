package com.coronaryai.media

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DicomCineMetadataTest {
    private fun validMetadata() = DicomCineMetadata(
        transferSyntaxUid = "1.2.840.10008.1.2.1",
        numberOfFrames = 3,
        rows = 512,
        columns = 512,
        samplesPerPixel = 1,
        photometricInterpretation = "MONOCHROME2",
        bitsAllocated = 16,
        bitsStored = 12,
        pixelRepresentation = 0,
        frameTimeMs = 33.3,
        frameTimeVectorMs = listOf(0.0, 33.3, 33.3),
        frameIncrementPointer = listOf(0x00181065),
        pixelSpacingRowMm = null,
        pixelSpacingColumnMm = null,
        primaryAngleDegrees = 0.0,
        secondaryAngleDegrees = 0.0,
        acquisitionDateTime = null
    )

    @Test
    fun acceptsConsistentMultiFrameMetadataWithoutAssumingCalibration() {
        val result = validMetadata().validate()
        assertTrue(result.structurallyValid)
        assertTrue(result.warnings.isEmpty())
    }

    @Test
    fun rejectsFrameTimeVectorWithWrongNumberOfEntries() {
        val result = validMetadata().copy(frameTimeVectorMs = listOf(0.0, 33.3)).validate()
        assertFalse(result.structurallyValid)
        assertTrue(result.warnings.any { it.contains("Frame Time Vector length") })
    }

    @Test
    fun rejectsInvalidPixelSpacingAndBitDepth() {
        val result = validMetadata().copy(
            pixelSpacingRowMm = -1.0,
            pixelSpacingColumnMm = 0.2,
            bitsStored = 17
        ).validate()
        assertFalse(result.structurallyValid)
        assertTrue(result.warnings.any { it.contains("Pixel Spacing row") })
        assertTrue(result.warnings.any { it.contains("Bits Stored") })
    }

    @Test
    fun requiresZeroAsFirstFrameTimeVectorIncrement() {
        val result = validMetadata().copy(frameTimeVectorMs = listOf(1.0, 33.3, 33.3)).validate()
        assertFalse(result.structurallyValid)
        assertTrue(result.warnings.any { it.contains("first Frame Time Vector") })
    }

    @Test
    fun allowsZeroFrameTimeForSingleFrameObjects() {
        val result = validMetadata().copy(
            numberOfFrames = 1,
            frameTimeMs = 0.0,
            frameTimeVectorMs = emptyList(),
            frameIncrementPointer = emptyList()
        ).validate()
        assertTrue(result.structurallyValid)
    }

    @Test
    fun doesNotRequirePixelSpacingForStructuralMetadataValidity() {
        val result = validMetadata().validate()
        assertTrue(result.structurallyValid)
    }
}
