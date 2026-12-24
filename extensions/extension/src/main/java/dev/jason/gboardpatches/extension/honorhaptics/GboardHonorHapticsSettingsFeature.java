package dev.jason.gboardpatches.extension.honorhaptics;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import dev.jason.gboardpatches.extension.R;
import dev.jason.gboardpatches.extension.honorhaptics.GboardHonorHapticsSettings.Snapshot;
import dev.jason.gboardpatches.extension.settings.GboardPatchesFeatureAvailability;
import dev.jason.gboardpatches.extension.settings.GboardPatchesIcons;
import dev.jason.gboardpatches.extension.settings.GboardPatchesSettingsContract;
import dev.jason.gboardpatches.extension.settings.GboardSettingsText;

/**
 * Honor Haptics settings: master toggle, style, strength, which keys click, and test
 * pads that play the same press + release pair as the keyboard.
 */
public final class GboardHonorHapticsSettingsFeature
        implements GboardPatchesSettingsContract.Feature {
    private static final String TAG = "GboardPatches";
    private static final long RELEASE_PREVIEW_DELAY_MS = 110L;

    private final String title;
    private final String summary;
    private final String entrySummary;
    private final String badge;
    private final String sectionFeature;
    private final String sectionKeys;
    private final String sectionTest;
    private final String errorTitle;
    private final String errorSummary;
    private final String[] styleLabels;

    public GboardHonorHapticsSettingsFeature(Context context) {
        title = text(context, R.string.gboard_patches_honor_haptics_title);
        summary = text(context, R.string.gboard_patches_honor_haptics_summary);
        entrySummary = text(context, R.string.gboard_patches_honor_haptics_entry_summary);
        badge = text(context, R.string.gboard_patches_header_badge);
        sectionFeature = text(context, R.string.gboard_patches_honor_haptics_section_feature);
        sectionKeys = text(context, R.string.gboard_patches_honor_haptics_section_keys);
        sectionTest = text(context, R.string.gboard_patches_honor_haptics_section_test);
        errorTitle = text(context, R.string.gboard_patches_flag_patch_error_title);
        errorSummary = text(context, R.string.gboard_patches_flag_patch_error_summary);
        styleLabels = new String[]{
                text(context, R.string.gboard_patches_honor_haptics_style_honor),
                text(context, R.string.gboard_patches_honor_haptics_style_crisp),
                text(context, R.string.gboard_patches_honor_haptics_style_soft),
                text(context, R.string.gboard_patches_honor_haptics_style_deep),
                text(context, R.string.gboard_patches_honor_haptics_style_light),
        };
    }

    @Override
    public String getEntryTitle() {
        return title;
    }

    @Override
    public String getEntrySummary() {
        return entrySummary;
    }

    @Override
    public int getEntryIcon() {
        return GboardPatchesIcons.BOLT;
    }

    @Override
    public String getEntryTone() {
        return "teal";
    }

    @Override
    public boolean isAvailable(Context context) {
        return GboardPatchesFeatureAvailability.hasFeature(context,
                GboardPatchesFeatureAvailability.FEATURE_HONOR_HAPTICS);
    }

    @Override
    public GboardPatchesSettingsContract.Screen buildScreen(
            GboardPatchesSettingsContract.FeatureHost host) {
        try {
            Context context = host == null ? null : host.getContext();
            if (context == null) {
                return unavailableScreen();
            }
            Snapshot snapshot = GboardHonorHapticsSettings.readRuntime(context);
            if (snapshot == null) {
                return unavailableScreen();
            }
            GboardHonorHapticsSupport.Status support =
                    GboardHonorHapticsSupport.read(context);
            String supportSummary = text(context, supportSummaryResource(support));

            List<GboardPatchesSettingsContract.Row> featureRows = new ArrayList<>();
            featureRows.add(new GboardPatchesSettingsContract.ToggleRow(
                    text(context, R.string.gboard_patches_honor_haptics_enabled_title),
                    text(context, R.string.gboard_patches_honor_haptics_enabled_summary),
                    true, snapshot.enabled, value -> {
                        if (!GboardHonorHapticsSettings.writeBoolean(context,
                                GboardHonorHapticsSettings.PREF_KEY_ENABLED, value)) {
                            GboardPatchesSettingsContract.refresh(host);
                        }
                    }));
            featureRows.add(new GboardPatchesSettingsContract.SelectorRow(
                    text(context, R.string.gboard_patches_honor_haptics_style_title),
                    text(context, R.string.gboard_patches_honor_haptics_style_summary),
                    styleLabels[snapshot.style], true,
                    () -> GboardPatchesSettingsContract.showChoiceDialog(host,
                            text(context,
                                    R.string.gboard_patches_honor_haptics_style_title),
                            styleLabels,
                            new String[]{"0", "1", "2", "3", "4"},
                            Integer.toString(snapshot.style), null, null, value -> {
                                int style = parseStyle(value);
                                if (GboardHonorHapticsSettings.writeInt(context,
                                        GboardHonorHapticsSettings.PREF_KEY_STYLE, style)) {
                                    previewPressAndRelease(context, "key", snapshot);
                                }
                                GboardPatchesSettingsContract.refresh(host);
                            })));
            featureRows.add(new GboardPatchesSettingsContract.SliderRow(
                    text(context, R.string.gboard_patches_honor_haptics_strength_title),
                    text(context, R.string.gboard_patches_honor_haptics_strength_summary),
                    0, 100, 1, snapshot.strength, true,
                    value -> value + "%",
                    value -> {
                        if (!GboardHonorHapticsSettings.writeInt(context,
                                GboardHonorHapticsSettings.PREF_KEY_STRENGTH, value)) {
                            GboardPatchesSettingsContract.refresh(host);
                        }
                    })
                    .setPreviewAction(
                            value -> GboardHonorHapticsRuntime.previewStrength(context, value))
                    .setDefaultValue(GboardHonorHapticsSettings.DEFAULT_STRENGTH,
                            text(context,
                                    R.string.gboard_patches_honor_haptics_strength_reset))
                    .setRangeLabels("0%", "100%"));

            List<GboardPatchesSettingsContract.Row> keyRows = Arrays.asList(
                    toggleRow(host, context,
                            R.string.gboard_patches_honor_haptics_release_title,
                            R.string.gboard_patches_honor_haptics_release_summary,
                            GboardHonorHapticsSettings.PREF_KEY_RELEASE, snapshot.release),
                    toggleRow(host, context,
                            R.string.gboard_patches_honor_haptics_space_title,
                            R.string.gboard_patches_honor_haptics_space_summary,
                            GboardHonorHapticsSettings.PREF_KEY_SPACE, snapshot.space),
                    toggleRow(host, context,
                            R.string.gboard_patches_honor_haptics_delete_title,
                            R.string.gboard_patches_honor_haptics_delete_summary,
                            GboardHonorHapticsSettings.PREF_KEY_DELETE, snapshot.delete),
                    toggleRow(host, context,
                            R.string.gboard_patches_honor_haptics_enter_title,
                            R.string.gboard_patches_honor_haptics_enter_summary,
                            GboardHonorHapticsSettings.PREF_KEY_ENTER, snapshot.enter));

            List<GboardPatchesSettingsContract.Row> testRows = Arrays.asList(
                    testRow(context, snapshot,
                            R.string.gboard_patches_honor_haptics_test_key_title, "key"),
                    testRow(context, snapshot,
                            R.string.gboard_patches_honor_haptics_test_space_title, "space"),
                    testRow(context, snapshot,
                            R.string.gboard_patches_honor_haptics_test_delete_title, "delete"),
                    testRow(context, snapshot,
                            R.string.gboard_patches_honor_haptics_test_enter_title, "enter"));

            return new GboardPatchesSettingsContract.Screen(title, badge, title, summary,
                    Collections.singletonList(new GboardPatchesSettingsContract.StatusBlock(
                            text(context,
                                    R.string.gboard_patches_honor_haptics_support_title),
                            supportSummary,
                            support == GboardHonorHapticsSupport.Status.FALLBACK
                                    ? GboardPatchesSettingsContract.StatusTone.WARNING
                                    : GboardPatchesSettingsContract.StatusTone.NEUTRAL)),
                    Arrays.asList(
                            new GboardPatchesSettingsContract.Section(
                                    sectionFeature, featureRows),
                            new GboardPatchesSettingsContract.Section(sectionKeys, keyRows),
                            new GboardPatchesSettingsContract.Section(sectionTest, testRows)),
                    GboardPatchesSettingsContract.RefreshPolicy.none(),
                    GboardPatchesSettingsContract.PanelStyle.FLAT);
        } catch (Throwable failure) {
            try {
                Log.w(TAG, "Failed to render Honor haptics settings", failure);
            } catch (Throwable ignored) {
                // The unavailable screen remains the fallback.
            }
            return unavailableScreen();
        }
    }

    private GboardPatchesSettingsContract.ToggleRow toggleRow(
            GboardPatchesSettingsContract.FeatureHost host, Context context,
            int titleResource, int summaryResource, String key, boolean checked) {
        return new GboardPatchesSettingsContract.ToggleRow(
                text(context, titleResource), text(context, summaryResource),
                true, checked, value -> {
                    if (!GboardHonorHapticsSettings.writeBoolean(context, key, value)) {
                        GboardPatchesSettingsContract.refresh(host);
                    }
                });
    }

    private GboardPatchesSettingsContract.CommandRow testRow(Context context,
            Snapshot snapshot, int titleResource, String which) {
        return new GboardPatchesSettingsContract.CommandRow(
                text(context, titleResource),
                text(context, R.string.gboard_patches_honor_haptics_test_summary),
                true, () -> previewPressAndRelease(context, which, snapshot));
    }

    /** The same two-stage click as the keyboard: press, then the lighter release. */
    private static void previewPressAndRelease(Context context, String which,
            Snapshot snapshot) {
        GboardHonorHapticsRuntime.preview(context, which);
        if (snapshot.release) {
            new Handler(Looper.getMainLooper()).postDelayed(
                    () -> GboardHonorHapticsRuntime.preview(context, "out"),
                    RELEASE_PREVIEW_DELAY_MS);
        }
    }

    private static int supportSummaryResource(GboardHonorHapticsSupport.Status support) {
        switch (support) {
            case FULL:
                return R.string.gboard_patches_honor_haptics_support_full;
            case NAMED_ONLY:
                return R.string.gboard_patches_honor_haptics_support_named_only;
            case WAVEFORM_ONLY:
                return R.string.gboard_patches_honor_haptics_support_waveform_only;
            case FALLBACK:
            default:
                return R.string.gboard_patches_honor_haptics_support_fallback;
        }
    }

    private static int parseStyle(String value) {
        try {
            return GboardHonorHapticsPolicy.clampStyle(Integer.parseInt(value));
        } catch (Throwable invalid) {
            return GboardHonorHapticsSettings.DEFAULT_STYLE;
        }
    }

    private GboardPatchesSettingsContract.Screen unavailableScreen() {
        return new GboardPatchesSettingsContract.Screen(title, badge, title, summary,
                Collections.singletonList(new GboardPatchesSettingsContract.StatusBlock(
                        errorTitle, errorSummary,
                        GboardPatchesSettingsContract.StatusTone.WARNING)),
                Collections.emptyList());
    }

    private static String text(Context context, int resource) {
        return GboardSettingsText.get(context, resource);
    }
}
