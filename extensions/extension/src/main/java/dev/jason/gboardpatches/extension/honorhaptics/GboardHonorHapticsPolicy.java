package dev.jason.gboardpatches.extension.honorhaptics;

/**
 * The tuned Honor effect table, kept free of Android types so it can be unit tested.
 *
 * <p>Adapted from LiquidGboard's Honor haptics (Copyright (C) 2026 Senthil &amp; Miya,
 * GPL-3.0): style 0 plays Honor's own named keyboard effects, the other styles play one
 * short custom transient per event on Honor's waveform engine. Every effect is a single
 * transient; multi-pulse waves and low-sharpness slices ring like a spring.
 */
public final class GboardHonorHapticsPolicy {
    public static final int STYLE_HONOR = 0;
    public static final int STYLE_CRISP = 1;
    public static final int STYLE_SOFT = 2;
    public static final int STYLE_DEEP = 3;
    public static final int STYLE_LIGHT = 4;
    public static final int STYLE_COUNT = 5;

    public enum Kind {
        KEY, SPACE, DELETE, REPEAT, ENTER, RELEASE, HANDLE, LONG, SHIFT, CAPS, LAYOUT
    }

    // Custom styles, modelled on Honor's keyboard effects: one transient, 3-6 ms drive,
    // high sharpness. {duration ms, intensity, sharpness}. Index 0 is the system style's
    // placeholder, used only if the named engine refuses and the waveform engine exists.
    //                                   system      crisp          soft          deep          light
    private static final int[][] IN = {{4, 100, 95}, {3, 90, 100}, {5, 70, 80}, {6, 100, 75}, {3, 60, 100}};
    // Lift-off: a short REVERSED pulse (negative drive, like Honor's click_keyboard_future):
    // the mass swings back the other way, which reads as the key springing out.
    private static final int[][] OUT = {{3, -45, 100}, {3, -45, 100}, {3, -32, 90}, {4, -50, 85}, {3, -28, 100}};

    private GboardHonorHapticsPolicy() {
    }

    public static int clampStyle(int style) {
        return Math.max(0, Math.min(STYLE_COUNT - 1, style));
    }

    public static int clampStrength(int strength) {
        return Math.max(0, Math.min(100, strength));
    }

    /** Exactly what Honor's own keyboards play for each event (style 0). */
    public static String namedEffect(Kind kind) {
        switch (kind) {
            case SPACE:
                return "haptic.common.click_keyboard_space";
            case DELETE:
                // The spelling is Honor's own, from its slices table.
                return "haptic.common.click_keyboard_delet";
            case RELEASE:
                // Honor's lightest, sharpest tick: a crisp "out".
                return "haptic.camera.zooming";
            case ENTER:
                return "haptic.common.click_keyboard_strong";
            case LONG:
                return "haptic.common.long_press_context_menu";
            case HANDLE:
                return "haptic.common.drag_cursor";
            case SHIFT:
                return "haptic.common.click_keyboard_2";
            case CAPS:
                return "haptic.common.double_click";
            case LAYOUT:
                return "haptic.common.click_keyboard_5";
            case REPEAT:
            case KEY:
            default:
                return "haptic.common.click_keyboard";
        }
    }

    /**
     * One custom transient for {@code kind}: {duration ms, signed intensity, sharpness}.
     * {@code strength} is the settings slider (0-100); {@code scale} is Gboard's own
     * custom-strength value for this press (30-100), so both controls compose.
     */
    public static int[] waveform(Kind kind, int style, int strength, int scale) {
        int[] in = IN[clampStyle(style)];
        int[] effect;
        switch (kind) {
            case RELEASE:
                effect = OUT[clampStyle(style)].clone();
                break;
            case SPACE:
                effect = new int[]{in[0] + 1, in[1], Math.max(40, in[2] - 35)};
                break;
            case DELETE:
                effect = new int[]{in[0], in[1], Math.max(45, in[2] - 30)};
                break;
            case REPEAT:
                effect = new int[]{in[0], in[1] * 8 / 10, Math.max(60, in[2] - 15)};
                break;
            case ENTER:
                effect = new int[]{in[0] + 2, in[1], Math.max(50, in[2] - 15)};
                break;
            case HANDLE:
                effect = new int[]{3, 45, 85};
                break;
            case LONG:
                effect = new int[]{6, 95, 85};
                break;
            case SHIFT:
                effect = new int[]{in[0], in[1] * 85 / 100, 100};
                break;
            case CAPS:
                effect = new int[]{in[0] + 2, in[1], 90};
                break;
            case LAYOUT:
                effect = new int[]{in[0] + 1, in[1] * 85 / 100, Math.max(50, in[2] - 20)};
                break;
            case KEY:
            default:
                effect = in.clone();
                break;
        }
        // Strength 0..100 -> 0.35x..1.15x of the tuned value.
        float gain = (0.35f + 0.8f * clampStrength(strength) / 100f) * scale / 100f;
        int amplitude = Math.round(effect[1] * gain);
        amplitude = amplitude < 0
                ? Math.max(-100, Math.min(-1, amplitude))
                : Math.max(1, Math.min(100, amplitude));
        effect[1] = amplitude;
        return effect;
    }

    /**
     * Key-press effects never fall back to a generic standard effect: without an Honor
     * engine they return false so Gboard's own performHapticFeedback keeps the phone's
     * default key feel. Only the extra events (release, glide, delete ticks, limits)
     * use the standard mapping.
     */
    public static boolean isKeyPressEffect(String type) {
        return type.startsWith("haptic.common.click_keyboard")
                || type.contains("long_press")
                || type.contains("drag_cursor")
                || type.contains("double_click");
    }
}
