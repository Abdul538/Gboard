package dev.jason.gboardpatches.extension.honorhaptics;

import android.content.Context;

/** Which of Honor's two haptic engines this device actually has. */
public final class GboardHonorHapticsSupport {
    public enum Status {
        /** Named effects and custom waveforms: every style works. */
        FULL,
        /** Named effects only: the Honor system style works, custom styles fall back. */
        NAMED_ONLY,
        /** Custom waveforms only: custom styles work, the system style uses them too. */
        WAVEFORM_ONLY,
        /** No Honor engine: key presses stay stock, extra ticks use standard haptics. */
        FALLBACK
    }

    private GboardHonorHapticsSupport() {
    }

    public static Status read(Context context) {
        if (context == null) {
            return Status.FALLBACK;
        }
        boolean named = GboardHonorHapticsRuntime.honorNamedAvailable(context);
        boolean waveform = GboardHonorHapticsRuntime.honorWaveformAvailable(context);
        if (named && waveform) {
            return Status.FULL;
        }
        if (named) {
            return Status.NAMED_ONLY;
        }
        if (waveform) {
            return Status.WAVEFORM_ONLY;
        }
        return Status.FALLBACK;
    }
}
