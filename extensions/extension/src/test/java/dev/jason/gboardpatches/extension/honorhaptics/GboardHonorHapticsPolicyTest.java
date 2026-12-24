package dev.jason.gboardpatches.extension.honorhaptics;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import dev.jason.gboardpatches.extension.honorhaptics.GboardHonorHapticsPolicy.Kind;
import org.junit.Test;

public class GboardHonorHapticsPolicyTest {
    @Test
    public void namedEffectsMatchHonorsKeyboardTable() {
        assertEquals("haptic.common.click_keyboard",
                GboardHonorHapticsPolicy.namedEffect(Kind.KEY));
        assertEquals("haptic.common.click_keyboard_space",
                GboardHonorHapticsPolicy.namedEffect(Kind.SPACE));
        // Honor's own spelling, from its slices table.
        assertEquals("haptic.common.click_keyboard_delet",
                GboardHonorHapticsPolicy.namedEffect(Kind.DELETE));
        assertEquals("haptic.common.click_keyboard_strong",
                GboardHonorHapticsPolicy.namedEffect(Kind.ENTER));
        assertEquals("haptic.camera.zooming",
                GboardHonorHapticsPolicy.namedEffect(Kind.RELEASE));
        assertEquals("haptic.common.long_press_context_menu",
                GboardHonorHapticsPolicy.namedEffect(Kind.LONG));
        assertEquals("haptic.common.drag_cursor",
                GboardHonorHapticsPolicy.namedEffect(Kind.HANDLE));
        assertEquals("haptic.common.click_keyboard_2",
                GboardHonorHapticsPolicy.namedEffect(Kind.SHIFT));
        assertEquals("haptic.common.double_click",
                GboardHonorHapticsPolicy.namedEffect(Kind.CAPS));
        assertEquals("haptic.common.click_keyboard_5",
                GboardHonorHapticsPolicy.namedEffect(Kind.LAYOUT));
    }

    @Test
    public void customWaveformsKeepTheTunedTransients() {
        // Crisp key at the default strength: 3 ms, 90 * (0.35 + 0.8 * 0.7) = 82.
        assertArrayEquals(new int[]{3, 82, 100},
                GboardHonorHapticsPolicy.waveform(Kind.KEY, 1, 70, 100));
        // Release is the reversed tick.
        assertArrayEquals(new int[]{3, -41, 100},
                GboardHonorHapticsPolicy.waveform(Kind.RELEASE, 1, 70, 100));
        // Space is a deeper thock: longer, much less sharp.
        assertArrayEquals(new int[]{4, 82, 65},
                GboardHonorHapticsPolicy.waveform(Kind.SPACE, 1, 70, 100));
        // Enter is longer and a little less sharp.
        assertArrayEquals(new int[]{5, 82, 85},
                GboardHonorHapticsPolicy.waveform(Kind.ENTER, 1, 70, 100));
        // Gboard's own custom-strength scale composes with the slider.
        assertArrayEquals(new int[]{3, 41, 100},
                GboardHonorHapticsPolicy.waveform(Kind.KEY, 1, 70, 50));
    }

    @Test
    public void strengthAndStyleAreClamped() {
        assertEquals(0, GboardHonorHapticsPolicy.clampStrength(-5));
        assertEquals(100, GboardHonorHapticsPolicy.clampStrength(250));
        assertEquals(0, GboardHonorHapticsPolicy.clampStyle(-1));
        assertEquals(4, GboardHonorHapticsPolicy.clampStyle(99));
        int[] effect = GboardHonorHapticsPolicy.waveform(Kind.KEY, 99, 250, 100);
        assertTrue(effect[1] >= 1 && effect[1] <= 100);
        int[] release = GboardHonorHapticsPolicy.waveform(Kind.RELEASE, 0, 0, 30);
        assertTrue(release[1] < 0 && release[1] >= -100);
    }

    @Test
    public void keyPressEffectsNeverUseTheStandardFallback() {
        assertTrue(GboardHonorHapticsPolicy.isKeyPressEffect(
                "haptic.common.click_keyboard"));
        assertTrue(GboardHonorHapticsPolicy.isKeyPressEffect(
                "haptic.common.click_keyboard_space"));
        assertTrue(GboardHonorHapticsPolicy.isKeyPressEffect(
                "haptic.common.long_press_context_menu"));
        assertTrue(GboardHonorHapticsPolicy.isKeyPressEffect(
                "haptic.common.drag_cursor"));
        assertTrue(GboardHonorHapticsPolicy.isKeyPressEffect(
                "haptic.common.double_click"));
        assertFalse(GboardHonorHapticsPolicy.isKeyPressEffect("haptic.camera.zooming"));
        assertFalse(GboardHonorHapticsPolicy.isKeyPressEffect(
                "haptic.common.limit_light"));
        assertFalse(GboardHonorHapticsPolicy.isKeyPressEffect("haptic.volume.change"));
    }
}
