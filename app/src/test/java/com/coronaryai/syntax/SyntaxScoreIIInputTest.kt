package com.coronaryai.syntax

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SyntaxScoreIIInputTest {
    private fun validInput(
        clinicalConfirmed: Boolean = false,
        anatomyConfirmed: Boolean = false
    ) = SyntaxScoreIIInput(
        anatomicalSyntaxScore = 24.5,
        ageYears = 67,
        sex = SyntaxIIClinicalSex.MALE,
        creatinineClearanceMlMin = 78.0,
        leftVentricularEjectionFractionPercent = 55.0,
        leftMainDisease = true,
        peripheralVascularDisease = false,
        chronicObstructivePulmonaryDisease = false,
        clinicalInputsConfirmedBySpecialist = clinicalConfirmed,
        anatomicalScoreConfirmedBySpecialist = anatomyConfirmed
    )

    @Test fun validInputsDoNotEnableUnimplementedCalculation() {
        val input = validInput(true, true)
        assertTrue(input.readyForValidatedScoreIIEngine)
        assertFalse(input.calculationAvailable)
    }

    @Test fun bothSpecialistConfirmationsAreRequired() {
        assertFalse(validInput(clinicalConfirmed = true).readyForValidatedScoreIIEngine)
        assertFalse(validInput(anatomyConfirmed = true).readyForValidatedScoreIIEngine)
        assertTrue(validInput(true, true).readyForValidatedScoreIIEngine)
    }

    @Test fun invalidAgeIsRejected() {
        assertRejected { validInput().copy(ageYears = 17) }
    }

    @Test fun invalidCreatinineClearanceIsRejected() {
        assertRejected { validInput().copy(creatinineClearanceMlMin = 0.0) }
    }

    @Test fun invalidLvefIsRejected() {
        assertRejected { validInput().copy(leftVentricularEjectionFractionPercent = 101.0) }
    }

    @Test fun invalidAnatomicalScoreIsRejected() {
        assertRejected { validInput().copy(anatomicalSyntaxScore = Double.NaN) }
    }

    private fun assertRejected(block: () -> Unit) {
        try {
            block()
            throw AssertionError("Expected IllegalArgumentException")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }
}
