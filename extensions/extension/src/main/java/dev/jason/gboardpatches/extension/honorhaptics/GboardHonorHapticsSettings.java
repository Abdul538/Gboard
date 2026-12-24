package dev.jason.gboardpatches.extension.honorhaptics;

import android.content.Context;
import android.content.SharedPreferences;

import dev.jason.gboardpatches.extension.settings.GboardPatchesSettings;

/**
 * Honor Haptics settings in the shared core Patches store, so the existing core backup module
 * includes them without a separate registration.
 *
 * <p>The master toggle has no stored default of its own: until the user chooses, it follows
 * whether this device actually has an Honor haptic engine. That keeps the patch working out of
 * the box on Honor phones without changing key feel on other phones, where the standard
 * Android fallback extras stay opt-in.
 */
public final class GboardHonorHapticsSettings {
    public static final String PREF_KEY_ENABLED = "pref_honor_haptics_enabled";
    public static final String PREF_KEY_STRENGTH = "pref_honor_haptics_strength";
    public static final String PREF_KEY_STYLE = "pref_honor_haptics_style";
    public static final String PREF_KEY_RELEASE = "pref_honor_haptics_release";
    public static final String PREF_KEY_SPACE = "pref_honor_haptics_space";
    public static final String PREF_KEY_DELETE = "pref_honor_haptics_delete";
    public static final String PREF_KEY_ENTER = "pref_honor_haptics_enter";

    public static final int DEFAULT_STRENGTH = 70;
    public static final int DEFAULT_STYLE = GboardHonorHapticsPolicy.STYLE_HONOR;

    private GboardHonorHapticsSettings() {
    }

    public static final class Snapshot {
        public final boolean enabled;
        public final int strength;
        public final int style;
        public final boolean release;
        public final boolean space;
        public final boolean delete;
        public final boolean enter;

        Snapshot(boolean enabled, int strength, int style, boolean release, boolean space,
                boolean delete, boolean enter) {
            this.enabled = enabled;
            this.strength = GboardHonorHapticsPolicy.clampStrength(strength);
            this.style = GboardHonorHapticsPolicy.clampStyle(style);
            this.release = release;
            this.space = space;
            this.delete = delete;
            this.enter = enter;
        }

        Snapshot withStrength(int newStrength) {
            return new Snapshot(enabled, newStrength, style, release, space, delete, enter);
        }
    }

    /**
     * Runtime read: {@code null} when credential-encrypted settings are unavailable (for
     * example before first unlock), which every caller treats as stock Gboard behaviour.
     */
    public static Snapshot readRuntime(Context context) {
        if (context == null) {
            return null;
        }
        return GboardPatchesSettings.readRuntimeSetting(context,
                preferences -> read(preferences,
                        GboardHonorHapticsRuntime.honorEngineAvailable(context)),
                (Snapshot) null);
    }

    static Snapshot read(SharedPreferences preferences, boolean defaultEnabled) {
        if (preferences == null) {
            return null;
        }
        return new Snapshot(
                readBoolean(preferences, PREF_KEY_ENABLED, defaultEnabled),
                readInt(preferences, PREF_KEY_STRENGTH, DEFAULT_STRENGTH),
                readInt(preferences, PREF_KEY_STYLE, DEFAULT_STYLE),
                readBoolean(preferences, PREF_KEY_RELEASE, true),
                readBoolean(preferences, PREF_KEY_SPACE, true),
                readBoolean(preferences, PREF_KEY_DELETE, true),
                readBoolean(preferences, PREF_KEY_ENTER, true));
    }

    public static boolean writeBoolean(Context context, String key, boolean value) {
        try {
            SharedPreferences preferences = GboardPatchesSettings.preferencesOrNull(context);
            return preferences != null && preferences.edit().putBoolean(key, value).commit();
        } catch (Throwable unavailable) {
            return false;
        }
    }

    public static boolean writeInt(Context context, String key, int value) {
        try {
            SharedPreferences preferences = GboardPatchesSettings.preferencesOrNull(context);
            return preferences != null && preferences.edit().putInt(key, value).commit();
        } catch (Throwable unavailable) {
            return false;
        }
    }

    private static boolean readBoolean(SharedPreferences preferences, String key,
            boolean fallback) {
        Object value = preferences.getAll().get(key);
        if (value instanceof Boolean bool) {
            return bool;
        }
        if (value instanceof String text) {
            if ("true".equalsIgnoreCase(text)) {
                return true;
            }
            if ("false".equalsIgnoreCase(text)) {
                return false;
            }
        }
        return fallback;
    }

    private static int readInt(SharedPreferences preferences, String key, int fallback) {
        Object value = preferences.getAll().get(key);
        if (value instanceof Number number) {
            return number.intValue();
        }
        if (value instanceof String text) {
            try {
                return Integer.parseInt(text.trim());
            } catch (NumberFormatException invalid) {
                return fallback;
            }
        }
        return fallback;
    }
}
