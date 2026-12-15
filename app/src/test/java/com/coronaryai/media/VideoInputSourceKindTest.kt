package com.coronaryai.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoInputSourceKindTest {
    @Test
    fun importedVideoKeepsGenericVideoProvenance() {
        assertEquals("VIDEO_INPUT", VideoInputSourceKind.IMPORTED_VIDEO.provenanceValue)
    }

    @Test
    fun phoneCameraRecordingIsExplicitlyTaggedAsMonitorCapture() {
        assertEquals("CAMERA_MONITOR", VideoInputSourceKind.PHONE_CAMERA_MONITOR.provenanceValue)
    }

    @Test
    fun videoSequenceFrameBudgetIsBoundedAndAllowsMoreTemporalSamplesThanBefore() {
        assertEquals(24, MAX_VIDEO_SEQUENCE_FRAMES)
        assertTrue(MAX_VIDEO_SEQUENCE_FRAMES <= 24)
    }
}
