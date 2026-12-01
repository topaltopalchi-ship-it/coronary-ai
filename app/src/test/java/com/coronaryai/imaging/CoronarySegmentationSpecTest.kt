package com.coronaryai.imaging

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CoronarySegmentationSpecTest {
    private val validBindings = listOf(
        CoronarySegmentationClassBinding(0, CoronarySegmentationRole.BACKGROUND, "background"),
        CoronarySegmentationClassBinding(1, CoronarySegmentationRole.VESSEL_LUMEN, "vessel_lumen"),
        CoronarySegmentationClassBinding(2, CoronarySegmentationRole.LESION_REGION, "lesion_region")
    )

    @Test
    fun acceptsOnlyExactModelIdentityVersionAndSpatialOutputContract() {
        val spec = (CoronarySegmentationSpec.create(
            "coronary-research", "0.1.0", 3, validBindings
        ) as CoronarySegmentationSpecResult.Accepted).spec

        assertEquals(
            null,
            spec.incompatibilityReason("coronary-research", "0.1.0", listOf(1, 64, 64, 3))
        )
        assertTrue(
            spec.incompatibilityReason("other-model", "0.1.0", listOf(1, 64, 64, 3)) != null
        )
        assertTrue(
            spec.incompatibilityReason("coronary-research", "0.2.0", listOf(1, 64, 64, 3)) != null
        )
        assertTrue(
            spec.incompatibilityReason("coronary-research", "0.1.0", listOf(1, 64, 64, 4)) != null
        )
        assertTrue(
            spec.incompatibilityReason("coronary-research", "0.1.0", listOf(1, 64, 0, 3)) != null
        )
        assertTrue(
            spec.incompatibilityReason("coronary-research", "0.1.0", listOf(2, 64, 64, 3)) != null
        )
    }

    @Test
    fun acceptsExplicitVersionedClassMapping() {
        val result = CoronarySegmentationSpec.create("coronary-research", "0.1.0", 3, validBindings)
        assertTrue(result is CoronarySegmentationSpecResult.Accepted)
        val spec = (result as CoronarySegmentationSpecResult.Accepted).spec
        assertEquals(1, spec.classIndexFor(CoronarySegmentationRole.VESSEL_LUMEN))
        assertEquals(2, spec.classIndexFor(CoronarySegmentationRole.LESION_REGION))
        assertFalse(spec.clinicalInterpretationAllowed)
    }

    @Test
    fun rejectsDuplicateClassIndices() {
        val result = CoronarySegmentationSpec.create(
            "coronary-research", "0.1.0", 3,
            validBindings.mapIndexed { index, binding ->
                if (index == 2) binding.copy(classIndex = 1) else binding
            }
        )
        assertTrue(result is CoronarySegmentationSpecResult.Rejected)
    }

    @Test
    fun rejectsMissingBackgroundOrLumenSemantic() {
        val noBackground = validBindings.filterNot { it.role == CoronarySegmentationRole.BACKGROUND }
        val noLumen = validBindings.filterNot { it.role == CoronarySegmentationRole.VESSEL_LUMEN }
        assertTrue(CoronarySegmentationSpec.create("m", "v", 3, noBackground) is CoronarySegmentationSpecResult.Rejected)
        assertTrue(CoronarySegmentationSpec.create("m", "v", 3, noLumen) is CoronarySegmentationSpecResult.Rejected)
    }

    @Test
    fun rejectsClassIndexOutsideModelOutputRange() {
        val invalid = validBindings.mapIndexed { index, binding ->
            if (index == 2) binding.copy(classIndex = 3) else binding
        }
        assertTrue(CoronarySegmentationSpec.create("m", "v", 3, invalid) is CoronarySegmentationSpecResult.Rejected)
    }
}
