package dev.jason.gboardpatches.extension.honorhaptics;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.UserManager;
import dev.jason.gboardpatches.extension.honorhaptics.GboardHonorHapticsSettings.Snapshot;
import dev.jason.gboardpatches.extension.settings.GboardPatchesSettings;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, manifest = Config.NONE)
@ConscryptMode(ConscryptMode.Mode.OFF)
public class GboardHonorHapticsSettingsTest {
    private Context context;
    private SharedPreferences preferences;

    @Before
    public void prepare() {
        context = RuntimeEnvironment.getApplication();
        Shadows.shadowOf(context.getSystemService(UserManager.class))
                .setUserUnlocked(true);
        preferences = context.getSharedPreferences(GboardPatchesSettings.PREF_FILE,
                Context.MODE_PRIVATE);
        preferences.edit().clear().commit();
    }

    @Test
    public void defaultsFollowTheHonorEngineAndLiquidGboardValues() {
        Snapshot honor = GboardHonorHapticsSettings.read(preferences, true);
        assertNotNull(honor);
        assertTrue(honor.enabled);
        assertEquals(70, honor.strength);
        assertEquals(GboardHonorHapticsPolicy.STYLE_HONOR, honor.style);
        assertTrue(honor.release);
        assertTrue(honor.space);
        assertTrue(honor.delete);
        assertTrue(honor.enter);

        Snapshot otherPhone = GboardHonorHapticsSettings.read(preferences, false);
        assertNotNull(otherPhone);
        assertFalse(otherPhone.enabled);
    }

    @Test
    public void storedValuesWinOverDefaultsAndAreClamped() {
        preferences.edit()
                .putBoolean(GboardHonorHapticsSettings.PREF_KEY_ENABLED, false)
                .putInt(GboardHonorHapticsSettings.PREF_KEY_STRENGTH, 250)
                .putInt(GboardHonorHapticsSettings.PREF_KEY_STYLE, 99)
                .putBoolean(GboardHonorHapticsSettings.PREF_KEY_RELEASE, false)
                .putString(GboardHonorHapticsSettings.PREF_KEY_SPACE, "false")
                .putString(GboardHonorHapticsSettings.PREF_KEY_DELETE, "true")
                .commit();
        Snapshot snapshot = GboardHonorHapticsSettings.read(preferences, true);
        assertNotNull(snapshot);
        assertFalse(snapshot.enabled);
        assertEquals(100, snapshot.strength);
        assertEquals(4, snapshot.style);
        assertFalse(snapshot.release);
        assertFalse(snapshot.space);
        assertTrue(snapshot.delete);
        assertTrue(snapshot.enter);
    }

    @Test
    public void malformedValuesFallBackToDefaults() {
        preferences.edit()
                .putInt(GboardHonorHapticsSettings.PREF_KEY_ENABLED, 1)
                .putString(GboardHonorHapticsSettings.PREF_KEY_STRENGTH, "loud")
                .commit();
        Snapshot snapshot = GboardHonorHapticsSettings.read(preferences, true);
        assertNotNull(snapshot);
        assertTrue(snapshot.enabled);
        assertEquals(70, snapshot.strength);
        assertNull(GboardHonorHapticsSettings.read(null, true));
    }

    @Test
    public void lockedUserPreservesStockBehaviour() {
        preferences.edit()
                .putBoolean(GboardHonorHapticsSettings.PREF_KEY_ENABLED, true)
                .commit();
        Shadows.shadowOf(context.getSystemService(UserManager.class))
                .setUserUnlocked(false);
        assertNull(GboardHonorHapticsSettings.readRuntime(context));
        assertFalse(GboardHonorHapticsSettings.writeBoolean(context,
                GboardHonorHapticsSettings.PREF_KEY_ENABLED, false));
    }

    @Test
    public void runtimeReadOnADeviceWithoutHonorDefaultsOff() {
        // Robolectric has no Honor classes, so the engine probe must fail closed.
        Snapshot snapshot = GboardHonorHapticsSettings.readRuntime(context);
        assertNotNull(snapshot);
        assertFalse(snapshot.enabled);
        assertEquals(GboardHonorHapticsSupport.Status.FALLBACK,
                GboardHonorHapticsSupport.read(context));
    }
}
