package com.coronaryai.syntax

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CoronarySegmentAnatomyRegistryTest {
    @Test
    fun mapsCoreLadLcxAndLeftMainSegments() {
        assertEquals(
            CoronarySegmentTerritory.LEFT_MAIN,
            (CoronarySegmentAnatomyRegistry.lookup("5", SyntaxCoronaryDominance.RIGHT)
                as CoronarySegmentLookup.Accepted).territory
        )
        assertEquals(
            CoronarySegmentTerritory.LAD,
            (CoronarySegmentAnatomyRegistry.lookup("6", SyntaxCoronaryDominance.RIGHT)
                as CoronarySegmentLookup.Accepted).territory
        )
        assertEquals(
            CoronarySegmentTerritory.LCX,
            (CoronarySegmentAnatomyRegistry.lookup("11", SyntaxCoronaryDominance.LEFT)
                as CoronarySegmentLookup.Accepted).territory
        )
    }

    @Test
    fun mapsRamusIntermediusSeparatelyFromLcxBranches() {
        assertEquals(
            CoronarySegmentTerritory.RAMUS_INTERMEDIUS,
            (CoronarySegmentAnatomyRegistry.lookup("12", SyntaxCoronaryDominance.RIGHT)
                as CoronarySegmentLookup.Accepted).territory
        )
        assertEquals(
            CoronarySegmentTerritory.LCX,
            (CoronarySegmentAnatomyRegistry.lookup("12a", SyntaxCoronaryDominance.RIGHT)
                as CoronarySegmentLookup.Accepted).territory
        )
        assertEquals(
            CoronarySegmentTerritory.LCX,
            (CoronarySegmentAnatomyRegistry.lookup("12b", SyntaxCoronaryDominance.LEFT)
                as CoronarySegmentLookup.Accepted).territory
        )
    }

    @Test
    fun resolvesPdaByConfirmedDominance() {
        assertEquals(
            CoronarySegmentTerritory.PDA,
            (CoronarySegmentAnatomyRegistry.lookup("4", SyntaxCoronaryDominance.RIGHT)
                as CoronarySegmentLookup.Accepted).territory
        )
        assertEquals(
            CoronarySegmentTerritory.PDA,
            (CoronarySegmentAnatomyRegistry.lookup("15", SyntaxCoronaryDominance.LEFT)
                as CoronarySegmentLookup.Accepted).territory
        )
        assertTrue(
            CoronarySegmentAnatomyRegistry.lookup("4", SyntaxCoronaryDominance.LEFT)
                is CoronarySegmentLookup.Rejected
        )
        assertTrue(
            CoronarySegmentAnatomyRegistry.lookup("15", SyntaxCoronaryDominance.RIGHT)
                is CoronarySegmentLookup.Rejected
        )
    }

    @Test
    fun rejectsUnknownAndNonApplicableSegments() {
        assertTrue(
            CoronarySegmentAnatomyRegistry.lookup("99", SyntaxCoronaryDominance.RIGHT)
                is CoronarySegmentLookup.Rejected
        )
        assertTrue(
            CoronarySegmentAnatomyRegistry.validateAssignments(
                setOf("6", "99"), SyntaxCoronaryDominance.RIGHT
            ).isNotEmpty()
        )
    }

    @Test
    fun normalizesSegmentCodeWhitespaceAndCase() {
        val result = CoronarySegmentAnatomyRegistry.lookup(" 9A ", SyntaxCoronaryDominance.RIGHT)
        assertTrue(result is CoronarySegmentLookup.Accepted)
        assertEquals("9a", (result as CoronarySegmentLookup.Accepted).segmentCode)
        assertEquals(CoronarySegmentTerritory.LAD, result.territory)
    }
}
