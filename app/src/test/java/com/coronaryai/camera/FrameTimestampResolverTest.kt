package com.coronaryai.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FrameTimestampResolverTest {
    @Test
    fun keepsMissingDicomTimeUnknownInsteadOfUsingMonotonicFallback() {
        assertNull(resolveAnalysisTimestampMillis("DICOM", null, 9_000_000L))
    }

    @Test
    fun preservesValidDicomSourceTime() {
        assertEquals(125L, resolveAnalysisTimestampMillis("DICOM", 125L, null))
    }

    @Test
    fun convertsCameraMonotonicNanosToMillis() {
        assertEquals(125L, resolveAnalysisTimestampMillis("CAMERA", null, 125_999_999L))
    }

    @Test
    fun prefersExplicitSourceTimeWhenAvailable() {
        assertEquals(77L, resolveAnalysisTimestampMillis("CAMERA", 77L, 125_000_000L))
    }

    @Test
    fun keepsUntimedNonDicomMediaUnknown() {
        assertNull(resolveAnalysisTimestampMillis("LOCAL_IMAGE", null, null))
    }
}
