package com.coronaryai.imaging

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CoronaryAnatomyLabelContractTest {
    @Test
    fun acceptsExplicitBackgroundAndAllThreeMajorVesselChannels() {
        val result = CoronaryAnatomyLabelContract.validate(
            outputLabels = listOf("background", "LAD", "LCX", "RCA", "OTHER", "UNCERTAIN"),
            outputShape = listOf(1, 256, 256, 6)
        )
        assertTrue(result is CoronaryAnatomyLabelContractResult.Accepted)
        val mapping = (result as CoronaryAnatomyLabelContractResult.Accepted).channelByLabel
        assertEquals(0, mapping[CoronaryVesselLabel.BACKGROUND])
        assertEquals(1, mapping[CoronaryVesselLabel.LAD])
        assertEquals(2, mapping[CoronaryVesselLabel.LCX])
        assertEquals(3, mapping[CoronaryVesselLabel.RCA])
    }

    @Test
    fun rejectsMissingMajorVesselChannel() {
        val result = CoronaryAnatomyLabelContract.validate(
            outputLabels = listOf("BACKGROUND", "LAD", "LCX"),
            outputShape = listOf(1, 64, 64, 3)
        )
        assertTrue(result is CoronaryAnatomyLabelContractResult.Rejected)
        assertTrue((result as CoronaryAnatomyLabelContractResult.Rejected).reason.contains("RCA"))
    }

    @Test
    fun rejectsDuplicateLabelsIgnoringCaseAndWhitespace() {
        val result = CoronaryAnatomyLabelContract.validate(
            outputLabels = listOf("BACKGROUND", "LAD", " lad ", "LCX", "RCA"),
            outputShape = listOf(1, 64, 64, 5)
        )
        assertTrue(result is CoronaryAnatomyLabelContractResult.Rejected)
    }

    @Test
    fun rejectsUnknownOrAmbiguousChannelNames() {
        val result = CoronaryAnatomyLabelContract.validate(
            outputLabels = listOf("BACKGROUND", "LAD", "LCX", "RCA", "VESSEL"),
            outputShape = listOf(1, 64, 64, 5)
        )
        assertTrue(result is CoronaryAnatomyLabelContractResult.Rejected)
    }

    @Test
    fun rejectsShapeThatDoesNotMatchChannelCount() {
        val result = CoronaryAnatomyLabelContract.validate(
            outputLabels = listOf("BACKGROUND", "LAD", "LCX", "RCA"),
            outputShape = listOf(1, 64, 64, 3)
        )
        assertTrue(result is CoronaryAnatomyLabelContractResult.Rejected)
    }
}
