package com.coronaryai.imaging

import org.junit.Assert.*
import org.junit.Test

class LocalModelPackageManifestReaderTest {
    private val valid = """
        {"schemaVersion":1,"taskId":"coronary_frame_segmentation",
        "modelId":"research-model","version":"1.0.0",
        "artifactFileName":"model.tflite","sha256":"${"a".repeat(64)}",
        "inputWidth":256,"inputHeight":256,"inputColorSpace":"RGB",
        "inputNormalization":"RGB_FLOAT32_0_1","outputShape":[1,64,64,2],
        "outputLabels":["background","vessel"],
        "outputSemantics":"unvalidated research output"}
    """.trimIndent()

    @Test fun parsesValidManifest() {
        val parsed = LocalModelPackageManifestReader.parse(valid.toByteArray())
        assertEquals("research-model", parsed.modelId)
        assertEquals(listOf(1, 64, 64, 2), parsed.outputShape)
        assertEquals(listOf("background", "vessel"), parsed.outputLabels)
    }

    @Test fun parsesExplicitSemanticRoles() {
        val withRoles = valid.dropLast(1) +
            ",\"outputClassRoles\":[\"background\",\"vessel_lumen\"]}"
        val parsed = LocalModelPackageManifestReader.parse(withRoles.toByteArray())
        assertEquals(listOf("background", "vessel_lumen"), parsed.outputClassRoles)
        assertTrue(parsed.toCoronarySegmentationSpec() is CoronarySegmentationSpecResult.Accepted)
    }

    @Test fun legacyManifestDoesNotInventSemanticClassRoles() {
        val parsed = LocalModelPackageManifestReader.parse(valid.toByteArray())
        assertTrue(parsed.toCoronarySegmentationSpec() is CoronarySegmentationSpecResult.Rejected)
    }

    @Test fun rejectsUnknownFieldsAndWrongTypes() {
        val unknown = valid.dropLast(1) + ",\"unexpected\":true}"
        assertThrows(IllegalArgumentException::class.java) {
            LocalModelPackageManifestReader.parse(unknown.toByteArray())
        }
        val wrongType = valid.replace("\"inputWidth\":256", "\"inputWidth\":256.0")
        assertThrows(IllegalArgumentException::class.java) {
            LocalModelPackageManifestReader.parse(wrongType.toByteArray())
        }
    }

    @Test fun rejectsDuplicateJsonKeysInsteadOfSilentlyOverwriting() {
        val duplicate = valid.replace("\"schemaVersion\":1", "\"schemaVersion\":1,\"schemaVersion\":1")
        assertThrows(IllegalArgumentException::class.java) {
            LocalModelPackageManifestReader.parse(duplicate.toByteArray())
        }
    }

    @Test fun rejectsEmptyOversizedAndMalformedUtf8() {
        assertThrows(IllegalArgumentException::class.java) {
            LocalModelPackageManifestReader.parse(byteArrayOf())
        }
        assertThrows(IllegalArgumentException::class.java) {
            LocalModelPackageManifestReader.parse(ByteArray(LocalModelPackageManifestReader.MAX_MANIFEST_BYTES + 1))
        }
        assertThrows(Exception::class.java) {
            LocalModelPackageManifestReader.parse(byteArrayOf(0xC3.toByte(), 0x28))
        }
    }
}
