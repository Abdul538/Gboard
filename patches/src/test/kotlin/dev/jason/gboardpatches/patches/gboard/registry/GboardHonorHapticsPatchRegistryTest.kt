package dev.jason.gboardpatches.patches.gboard.registry

import dev.jason.gboardpatches.patches.gboard.features.honorhaptics.gboardHonorHapticsBytecodePatch
import dev.jason.gboardpatches.patches.gboard.features.honorhaptics.gboardHonorHapticsFeatureMarkerPatch
import dev.jason.gboardpatches.patches.gboard.shared.gboardPatchesSettingsPatch
import dev.jason.gboardpatches.patches.gboard.shared.generated.GboardTargetAdmission
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class GboardHonorHapticsPatchRegistryTest {
    @Test
    fun honorHapticsIsAnIndependentDefaultEnabledPublicPatch() {
        val patch = gboardHonorHapticsPatch
        assertEquals("Honor Haptics", patch.name)
        assertTrue(patch.default)
        assertTrue(
            patch.description.orEmpty().contains("Honor's Magic Haptics engine"),
        )
        assertEquals(
            listOf(
                gboardPatchesSettingsPatch,
                gboardHonorHapticsFeatureMarkerPatch,
                gboardHonorHapticsBytecodePatch,
            ),
            patch.dependencies.toList(),
        )
        assertSame(
            patch,
            GboardPublishedPatchCatalog.morpheRegistrations.single {
                it.name == "Honor Haptics"
            },
        )
        assertEquals(
            setOf("honor_haptics.bytecode"),
            GboardTargetAdmission.admittedContributionIdsByFeature["honor_haptics"],
        )
    }
}
