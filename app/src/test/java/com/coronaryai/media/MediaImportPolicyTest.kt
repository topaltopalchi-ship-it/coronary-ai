package com.coronaryai.media

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaImportPolicyTest {
    @Test
    fun singleImageModeAcceptsImageMimeTypes() {
        assertTrue(MediaImportPolicy.isSupported("image/jpeg", "angiogram.jpg", imagesOnly = true))
        assertTrue(MediaImportPolicy.isSupported("image/png", "angiogram.png", imagesOnly = true))
    }

    @Test
    fun singleImageModeUsesKnownExtensionForGenericProviderMime() {
        assertTrue(MediaImportPolicy.isSupported("application/octet-stream", "angiogram.webp", imagesOnly = true))
        assertTrue(MediaImportPolicy.isSupported(null, "angiogram.tiff", imagesOnly = true))
    }

    @Test
    fun singleImageModeRejectsVideoDicomAndUnknownFiles() {
        assertFalse(MediaImportPolicy.isSupported("video/mp4", "angiogram.mp4", imagesOnly = true))
        assertFalse(MediaImportPolicy.isSupported("application/dicom", "study.dcm", imagesOnly = true))
        assertFalse(MediaImportPolicy.isSupported("application/octet-stream", "study.bin", imagesOnly = true))
    }

    @Test
    fun generalImportModePreservesVideoAndDicomSupport() {
        assertTrue(MediaImportPolicy.isSupported("video/mp4", "run.mp4", imagesOnly = false))
        assertTrue(MediaImportPolicy.isSupported("application/dicom", "study.dcm", imagesOnly = false))
        assertTrue(MediaImportPolicy.isSupported("application/octet-stream", "study.dcm", imagesOnly = false))
    }

    @Test
    fun imageModeDoesNotTrustImageExtensionWhenProviderReportsNonImageMime() {
        assertFalse(MediaImportPolicy.isSupported("video/mp4", "mislabelled.jpg", imagesOnly = true))
    }
}
