package dev.jason.gboardpatches.patches.gboard.features.honorhaptics

import app.morphe.patcher.patch.resourcePatch
import dev.jason.gboardpatches.patches.gboard.features.featureflags.applyFeatureMarker
import dev.jason.gboardpatches.patches.shared.Constants.COMPATIBILITY_GBOARD

internal const val HONOR_HAPTICS_FEATURE_MARKER =
    "dev.jason.gboardpatches.feature.honor_haptics"

internal val gboardHonorHapticsFeatureMarkerPatch = resourcePatch(
    description = "Mark the independently selected Honor Haptics feature.",
) {
    compatibleWith(COMPATIBILITY_GBOARD)
    finalize { applyFeatureMarker(HONOR_HAPTICS_FEATURE_MARKER) }
}
