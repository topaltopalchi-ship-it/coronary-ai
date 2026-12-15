package com.coronaryai.imaging

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class ComplicationFrameEvidenceMapperTest {

    private fun provenance(
        index: Long,
        source: String = "cine-1",
        view: String = "LAO-CRA",
        timestamp: Long? = index * 40L
    ) = FrameProvenance(
        sourceId = source,
        frameIndex = index,
        timestampMillis = timestamp,
        sourceKind = "VIDEO_INPUT",
        originalWidth = 640,
        originalHeight = 480,
        rotationDegrees = 0,
        viewIdentifier = view
    )

    @Test
    fun mapsOnlyRequestedFramesAndPreservesTemporalAndViewProvenance() {
        val mapped = ComplicationFrameEvidenceMapper.fromProvenance(
            provenance = listOf(provenance(0), provenance(2), provenance(1)),
            sourceId = "cine-1",
            frameIndices = setOf(0L, 2L)
        )

        assertEquals(listOf(0, 2), mapped.map { it.frameIndex })
        assertEquals(listOf(0L, 80L), mapped.map { it.timestampMillis })
        assertEquals(listOf("LAO-CRA", "LAO-CRA"), mapped.map { it.viewIdentifier })
        assertEquals(listOf(null, null), mapped.map { it.cardiacPhase })
    }

    @Test
    fun rejectsMissingRequestedFrameInsteadOfReturningPartialEvidence() {
        assertThrows(IllegalArgumentException::class.java) {
            ComplicationFrameEvidenceMapper.fromProvenance(
                provenance = listOf(provenance(0)),
                sourceId = "cine-1",
                frameIndices = setOf(0L, 1L)
            )
        }
    }

    @Test
    fun rejectsWrongSourceAndBlankView() {
        assertThrows(IllegalArgumentException::class.java) {
            ComplicationFrameEvidenceMapper.fromProvenance(
                provenance = listOf(provenance(0, source = "other")),
                sourceId = "cine-1",
                frameIndices = setOf(0L)
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            ComplicationFrameEvidenceMapper.fromProvenance(
                provenance = listOf(provenance(0, view = "")),
                sourceId = "cine-1",
                frameIndices = setOf(0L)
            )
        }
    }

    @Test
    fun rejectsFrameIndexOutsideContractRange() {
        assertThrows(IllegalArgumentException::class.java) {
            ComplicationFrameEvidenceMapper.fromProvenance(
                provenance = listOf(provenance(Int.MAX_VALUE.toLong() + 1L)),
                sourceId = "cine-1",
                frameIndices = setOf(Int.MAX_VALUE.toLong() + 1L)
            )
        }
    }
}
