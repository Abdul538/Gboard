package dev.jason.gboardpatches.extension.honorhaptics;

import android.content.Context;
import android.os.Build;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.util.Log;
import android.util.SparseArray;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;

import java.lang.ref.WeakReference;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.Locale;

import dev.jason.gboardpatches.extension.honorhaptics.GboardHonorHapticsPolicy.Kind;
import dev.jason.gboardpatches.extension.honorhaptics.GboardHonorHapticsSettings.Snapshot;

/**
 * Honor Magic Haptics for Gboard, adapted from LiquidGboard's haptics feature
 * (Copyright (C) 2026 Senthil &amp; Miya, GPL-3.0). The MagicOS haptic APIs belong to
 * Honor; they are reached by reflection only, so nothing here needs Honor compile-time
 * stubs and every call fails closed on other phones.
 *
 * <p>Feel: real key travel. Finger down is one firm, short click ("in"); finger up is a
 * lighter, sharper reversed tick ("out"). Gboard still decides when to vibrate, so its
 * own vibration toggle is respected; the extra effects (release, glide, held-delete
 * ticks) pause when Gboard stops asking. If settings are unavailable or the feature is
 * off, every entry point preserves the stock path.
 *
 * <p>Bytecode hooks (see the honorhaptics patch):
 * <ul>
 *   <li>every View.performHapticFeedback(int) in PressEffectPlayerImpl -&gt; perform</li>
 *   <li>its (View, int) effect entry point -&gt; note</li>
 *   <li>its (int) custom-strength entry point -&gt; vibrate</li>
 *   <li>InputView.dispatchTouchEvent -&gt; touch (observer only, never consumes)</li>
 *   <li>IME onUpdateSelection -&gt; selection</li>
 * </ul>
 */
@SuppressWarnings("unused")
public final class GboardHonorHapticsRuntime {
    private static final String TAG = "GboardPatches";
    private static final int TRANSIENT = 0;
    private static final int CHANNEL = 0;
    private static final int USAGE_GAME = 5; // proven in Orb; plays as UI feedback
    private static final int TAG_KIND = 0x6c6b0030;

    private GboardHonorHapticsRuntime() {
    }

    // ---- touch tracking: which key each finger went down on

    private static final SparseArray<WeakReference<View>> downKey = new SparseArray<>();
    private static final SparseArray<float[]> downAt = new SparseArray<>();
    private static WeakReference<View> touchedKeyRef;
    private static long touchedAt;
    private static WeakReference<View> lastViewRef;
    private static long lastDownAt;
    private static long deleteDownAt;
    private static long lastTickAt;
    private static int deleteRun;
    private static long lastShiftAt;
    private static long shiftPressAt;
    private static Kind shiftKind = Kind.SHIFT;
    private static boolean limitPlayed;
    /** Last caret position Gboard reported, -1 unknown: no IPC to the app needed. */
    private static volatile int caret = -1;

    private static View touchedKey() {
        return touchedKeyRef == null ? null : touchedKeyRef.get();
    }

    private static boolean isHeld(View key) {
        for (int i = 0; i < downKey.size(); i++) {
            WeakReference<View> ref = downKey.valueAt(i);
            if (ref != null && ref.get() == key) {
                return true;
            }
        }
        return false;
    }

    /** Observer hook at the start of InputView.dispatchTouchEvent; never consumes. */
    public static void touch(View root, MotionEvent event) {
        try {
            int action = event.getActionMasked();
            int index = event.getActionIndex();
            int pointerId = event.getPointerId(index);
            if (action == MotionEvent.ACTION_DOWN
                    || action == MotionEvent.ACTION_POINTER_DOWN) {
                Snapshot snapshot = GboardHonorHapticsSettings.readRuntime(root.getContext());
                if (snapshot == null || !snapshot.enabled) {
                    if (action == MotionEvent.ACTION_DOWN) {
                        clearTouchState();
                    }
                    return;
                }
                View key = keyAt(root, event.getX(index), event.getY(index));
                long now = SystemClock.uptimeMillis();
                if (key != null || action == MotionEvent.ACTION_DOWN) {
                    touchedKeyRef = key == null ? null : new WeakReference<>(key);
                    touchedAt = now;
                }
                if (key != null) {
                    keyDown();
                }
                if (action == MotionEvent.ACTION_DOWN) {
                    // A new gesture: anything left from a lost UP is stale.
                    downKey.clear();
                    downAt.clear();
                    glideKeyRef = key == null ? null : new WeakReference<>(key);
                    glideOn = false;
                    deleteRun = 0;
                    limitPlayed = false;
                    deleteDownAt = 0;
                }
                downKey.put(pointerId, key == null ? null : new WeakReference<>(key));
                if (isDelete(key)) {
                    deleteDownAt = now;
                }
                downAt.put(pointerId,
                        new float[]{event.getX(index), event.getY(index), now});
            } else if (action == MotionEvent.ACTION_UP
                    || action == MotionEvent.ACTION_POINTER_UP) {
                WeakReference<View> ref = downKey.get(pointerId);
                View key = ref == null ? null : ref.get();
                float[] down = downAt.get(pointerId);
                downKey.remove(pointerId);
                downAt.remove(pointerId);
                // The key lets go only with its last finger.
                boolean stillHeld = key != null && isHeld(key);
                if (isDelete(key) && !stillHeld) {
                    deleteDownAt = 0;
                }
                if (key == null || down == null || stillHeld) {
                    return;
                }
                float dx = event.getX(index) - down[0];
                float dy = event.getY(index) - down[1];
                float slop = 24 * root.getResources().getDisplayMetrics().density;
                long held = SystemClock.uptimeMillis() - (long) down[2];
                // No "out" click after a glide swipe, a long press, or a cursor drag.
                if (dx * dx + dy * dy > slop * slop || held > 450) {
                    return;
                }
                release(key);
            } else if (action == MotionEvent.ACTION_MOVE) {
                if (event.getPointerCount() == 1) {
                    glide(root, event);
                }
            } else if (action == MotionEvent.ACTION_CANCEL) {
                clearTouchState();
            }
        } catch (Throwable failure) {
            logFailure("Honor haptics touch", failure);
        }
    }

    private static void clearTouchState() {
        deleteDownAt = 0;
        downKey.clear();
        downAt.clear();
        glideOn = false;
    }

    /** The press played nothing (its category is off): no "out" click may follow it. */
    private static boolean silenced(Snapshot snapshot, Kind kind) {
        switch (kind) {
            case SPACE:
                return !snapshot.space;
            case DELETE:
            case REPEAT:
                return !snapshot.delete;
            case ENTER:
                return !snapshot.enter;
            default:
                return false;
        }
    }

    private static boolean isDelete(View key) {
        return key != null && "delete".equals(kindName(key));
    }

    /** What a key is, from its resource id / description; cached on the view. */
    private static String kindName(View key) {
        Object cached = key.getTag(TAG_KIND);
        CharSequence description = key.getContentDescription();
        String text = description == null
                ? "" : description.toString().toLowerCase(Locale.ROOT);
        if (cached instanceof String[] pair && text.equals(pair[1])) {
            return pair[0];
        }
        String id = "";
        try {
            if (key.getId() != View.NO_ID) {
                id = key.getResources().getResourceEntryName(key.getId())
                        .toLowerCase(Locale.ROOT);
            }
        } catch (Throwable ignored) {
            // The description alone still classifies most keys.
        }
        String kind;
        if (id.contains("space") || text.equals("space")) {
            kind = "space";
        } else if (id.contains("del") || text.contains("delete")
                || text.contains("backspace")) {
            kind = "delete";
        } else if (id.contains("shift") || text.startsWith("shift")
                || text.contains("caps lock")) {
            kind = "shift";
        } else if (id.contains("enter") || id.endsWith("ime_action")
                || text.equals("enter") || text.equals("search") || text.equals("send")
                || text.equals("done") || text.equals("next") || text.equals("go")
                || text.equals("previous")) {
            kind = "enter";
        } else if (id.contains("switch") || id.contains("symbol") || id.contains("emoji")
                || id.contains("language") || text.contains("symbols")
                || text.equals("letters") || text.contains("emoji")
                || text.contains("switch to") || text.contains("next language")
                || text.contains("numbers")) {
            kind = "layout";
        } else {
            kind = "key";
        }
        key.setTag(TAG_KIND, new String[]{kind, text});
        return kind;
    }

    /**
     * IME onUpdateSelection hook. While delete is held, each removed character arrives
     * here: tick like a slider's detents; whole-word jumps get a firmer detent.
     */
    public static void selection(int oldStart, int oldEnd, int newStart) {
        caret = newStart;
        try {
            if (deleteDownAt == 0 || newStart >= oldStart) {
                return;
            }
            long now = SystemClock.uptimeMillis();
            if (now - deleteDownAt < 300) {
                return; // The first delete already clicked.
            }
            if (now - lastTickAt < 14) {
                return; // Driver minimum interval is about 12 ms.
            }
            lastTickAt = now;
            View key = touchedKey();
            if (key == null) {
                return;
            }
            Snapshot snapshot = GboardHonorHapticsSettings.readRuntime(key.getContext());
            if (snapshot == null || !snapshot.enabled || !snapshot.delete
                    || !hostVibrates) {
                return;
            }
            boolean word = oldStart - newStart > 1;
            deleteRun++;
            if (word) {
                named(key.getContext(), "haptic.camera.common");
            } else {
                // The longer you hold, the firmer each detent, so the run builds up
                // instead of buzzing flat.
                int amplitude = 38 + Math.min(40, deleteRun * 3);
                if (!play(key.getContext(), 3, amplitude, 100)) {
                    named(key.getContext(), "haptic.camera.zooming");
                }
            }
        } catch (Throwable failure) {
            logFailure("Honor haptics selection tick", failure);
        }
    }

    // ---- Gboard's own vibration toggle, inferred from what it does

    /**
     * Gboard asks for a haptic on every key press while its vibration is on. Reading its
     * preference would need its private key name, which differs between versions, so the
     * extra effects follow the requests: set by each request, cleared after three key
     * presses in a row that got none.
     */
    private static boolean hostVibrates;
    private static boolean awaitingAsk;
    private static int misses;
    private static final int MISS_LIMIT = 3;

    private static void gboardAsked() {
        hostVibrates = true;
        awaitingAsk = false;
        misses = 0;
    }

    /** A key went down: did the previous key press get its haptic request? */
    private static void keyDown() {
        if (awaitingAsk && ++misses >= MISS_LIMIT) {
            hostVibrates = false;
        }
        awaitingAsk = true;
    }

    // ---- glide typing: a fine tick each time the finger crosses into another letter

    private static WeakReference<View> glideKeyRef;
    private static boolean glideOn;
    private static long lastGlideAt;
    private static long lastGlideScanAt;

    private static void glide(View root, MotionEvent event) {
        View first = touchedKey();
        if (first == null || isDelete(first) || "space".equals(kindName(first))
                || isCandidate(first)) {
            return; // Cursor drag, swipe-delete, or the suggestion strip.
        }
        float[] down = downAt.get(event.getPointerId(0));
        if (down == null) {
            return;
        }
        long now = SystemClock.uptimeMillis();
        if (!glideOn) {
            float dx = event.getX() - down[0];
            float dy = event.getY() - down[1];
            float slop = 18 * root.getResources().getDisplayMetrics().density;
            if (dx * dx + dy * dy < slop * slop) {
                return;
            }
            glideOn = true;
        }
        if (now - lastGlideScanAt < 12) {
            return; // Hit-test at most about 80 Hz.
        }
        lastGlideScanAt = now;
        View key = keyAt(root, event.getX(), event.getY());
        View glideKey = glideKeyRef == null ? null : glideKeyRef.get();
        if (key == null || key == glideKey || now - lastGlideAt < 35) {
            return; // Throttled crossings tick on the next scan.
        }
        glideKeyRef = new WeakReference<>(key);
        if (isCandidate(key)) {
            return;
        }
        lastGlideAt = now;
        Snapshot snapshot = GboardHonorHapticsSettings.readRuntime(key.getContext());
        if (snapshot != null && snapshot.enabled && hostVibrates) {
            named(key.getContext(), "haptic.volume.change");
        }
    }

    // ---- delete on an empty field: a boundary bump after the click

    private static void checkEmpty(View key, Snapshot snapshot) {
        if (limitPlayed || snapshot == null || !snapshot.enabled || !snapshot.delete
                || !hostVibrates) {
            return;
        }
        // Nothing before the cursor = delete hits the wall. The caret Gboard already
        // reported avoids a synchronous IPC per delete tap.
        if (caret == 0) {
            limitPlayed = true; // Once per hold.
            named(key.getContext(), "haptic.common.limit_light");
        }
    }

    /** Suggestion-strip cell: glide ticks must not fire while crossing candidates. */
    private static boolean isCandidate(View view) {
        for (Object parent = view.getParent(); parent instanceof View;
                parent = ((View) parent).getParent()) {
            String name = parent.getClass().getName();
            if (name.contains("ReadingText")) {
                return false; // Number-pad operator column: real keys.
            }
            if (name.contains("CandidatesHolder")) {
                return true;
            }
        }
        return false;
    }

    /** Deepest visible SoftKeyView under (x, y), in root coordinates. */
    private static View keyAt(View root, float x, float y) {
        return root instanceof ViewGroup ? find((ViewGroup) root, x, y) : null;
    }

    private static View find(ViewGroup group, float x, float y) {
        for (int i = group.getChildCount() - 1; i >= 0; i--) {
            View child = group.getChildAt(i);
            if (child.getVisibility() != View.VISIBLE) {
                continue;
            }
            float cx = x + group.getScrollX() - child.getLeft() - child.getTranslationX();
            float cy = y + group.getScrollY() - child.getTop() - child.getTranslationY();
            if (cx < 0 || cy < 0 || cx >= child.getWidth() || cy >= child.getHeight()) {
                continue;
            }
            if (child.getClass().getName().endsWith("SoftKeyView")) {
                return child;
            }
            if (child instanceof ViewGroup) {
                View found = find((ViewGroup) child, cx, cy);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    // ---- Honor's named-effect engine (VibratorEx)

    private static Object vibratorEx;
    private static Method setHwVibrator;
    private static boolean triedNamed;

    /** True when Honor's named-effect API is present and supports the keyboard click. */
    public static synchronized boolean honorNamedAvailable(Context context) {
        ensureNamed(context);
        return vibratorEx != null;
    }

    /** True when Honor's custom waveform API is present. */
    public static boolean honorWaveformAvailable(Context context) {
        return initWaveform(context);
    }

    /** Either Honor engine: the master toggle's default before the user chooses. */
    public static boolean honorEngineAvailable(Context context) {
        return context != null
                && (honorNamedAvailable(context) || honorWaveformAvailable(context));
    }

    private static synchronized void ensureNamed(Context context) {
        if (triedNamed || context == null) {
            return;
        }
        triedNamed = true;
        try {
            Class<?> cls = Class.forName("com.hihonor.android.os.VibratorEx");
            Object instance = cls.getConstructor(Context.class)
                    .newInstance(context.getApplicationContext());
            Method setter = cls.getMethod("setHwVibrator", String.class);
            boolean supported = Boolean.TRUE.equals(
                    cls.getMethod("isSupportHwVibrator", String.class)
                            .invoke(instance, "haptic.common.click_keyboard"));
            if (supported) {
                vibratorEx = instance;
                setHwVibrator = setter;
            }
        } catch (Throwable unavailable) {
            vibratorEx = null;
            setHwVibrator = null;
        }
    }

    private static boolean named(Context context, String type) {
        ensureNamed(context);
        if (vibratorEx == null) {
            return standard(context, type);
        }
        try {
            setHwVibrator.invoke(vibratorEx, type);
            return true;
        } catch (Throwable failure) {
            logFailure("Honor named haptic " + type, failure);
            return standard(context, type);
        }
    }

    // ---- other phones: Honor's named effects mapped onto standard Android haptics

    private static Vibrator systemVibrator;
    private static Boolean primitivesSupported;

    private static boolean standard(Context context, String type) {
        if (GboardHonorHapticsPolicy.isKeyPressEffect(type)) {
            return false; // Gboard's own click keeps the phone's default key feel.
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return false; // createPredefined needs API 29.
        }
        try {
            if (systemVibrator == null) {
                systemVibrator = (Vibrator) context.getApplicationContext()
                        .getSystemService(Context.VIBRATOR_SERVICE);
                if (systemVibrator == null || !systemVibrator.hasVibrator()) {
                    systemVibrator = null;
                    return false;
                }
            }
            int primitive;
            float scale;
            int fallback = VibrationEffect.EFFECT_TICK;
            switch (type) {
                case "haptic.common.drag_into":
                    primitive = VibrationEffect.Composition.PRIMITIVE_THUD;
                    scale = 0.5f;
                    fallback = VibrationEffect.EFFECT_CLICK;
                    break;
                case "haptic.common.pinch":
                    primitive = VibrationEffect.Composition.PRIMITIVE_LOW_TICK;
                    scale = 0.8f;
                    break;
                case "haptic.common.notice":
                    primitive = VibrationEffect.Composition.PRIMITIVE_CLICK;
                    scale = 0.6f;
                    fallback = VibrationEffect.EFFECT_CLICK;
                    break;
                case "haptic.camera.click_up":
                    primitive = VibrationEffect.Composition.PRIMITIVE_CLICK;
                    scale = 0.8f;
                    fallback = VibrationEffect.EFFECT_CLICK;
                    break;
                case "haptic.input.voice_enter":
                    primitive = VibrationEffect.Composition.PRIMITIVE_QUICK_RISE;
                    scale = 0.6f;
                    fallback = VibrationEffect.EFFECT_CLICK;
                    break;
                case "haptic.input.voice_end":
                    primitive = VibrationEffect.Composition.PRIMITIVE_QUICK_FALL;
                    scale = 0.6f;
                    fallback = VibrationEffect.EFFECT_CLICK;
                    break;
                case "haptic.common.limit_light":
                    primitive = VibrationEffect.Composition.PRIMITIVE_CLICK;
                    scale = 0.4f;
                    break;
                case "haptic.camera.common":
                    primitive = VibrationEffect.Composition.PRIMITIVE_TICK;
                    scale = 0.8f;
                    break;
                default:
                    primitive = VibrationEffect.Composition.PRIMITIVE_TICK;
                    scale = 0.45f; // Detents, glide, slider, release.
                    break;
            }
            if (primitivesSupported == null) {
                primitivesSupported = Build.VERSION.SDK_INT >= 31
                        && systemVibrator.areAllPrimitivesSupported(
                                VibrationEffect.Composition.PRIMITIVE_TICK,
                                VibrationEffect.Composition.PRIMITIVE_CLICK,
                                VibrationEffect.Composition.PRIMITIVE_LOW_TICK,
                                VibrationEffect.Composition.PRIMITIVE_THUD,
                                VibrationEffect.Composition.PRIMITIVE_QUICK_RISE,
                                VibrationEffect.Composition.PRIMITIVE_QUICK_FALL);
            }
            VibrationEffect effect = Build.VERSION.SDK_INT >= 31 && primitivesSupported
                    ? VibrationEffect.startComposition()
                            .addPrimitive(primitive, scale).compose()
                    : VibrationEffect.createPredefined(fallback);
            systemVibrator.vibrate(effect);
            return true;
        } catch (Throwable unavailable) {
            return false;
        }
    }

    // ---- Gboard press hooks

    /** Drop-in for View.performHapticFeedback(int) inside PressEffectPlayerImpl. */
    public static boolean perform(View view, int constant) {
        try {
            Context context = view.getContext();
            Snapshot snapshot = GboardHonorHapticsSettings.readRuntime(context);
            if (snapshot == null || !snapshot.enabled) {
                return view.performHapticFeedback(constant);
            }
            Kind kind;
            switch (constant) {
                case HapticFeedbackConstants.KEYBOARD_TAP:
                case HapticFeedbackConstants.VIRTUAL_KEY:
                    kind = classify(view, snapshot);
                    break;
                case HapticFeedbackConstants.KEYBOARD_RELEASE:
                case HapticFeedbackConstants.VIRTUAL_KEY_RELEASE:
                    // touch() plays our own "out" click (or none when it is off):
                    // Gboard's release effect is never wanted on top of it.
                    return true;
                case HapticFeedbackConstants.TEXT_HANDLE_MOVE:
                case HapticFeedbackConstants.CLOCK_TICK:
                    kind = Kind.HANDLE;
                    break;
                case HapticFeedbackConstants.LONG_PRESS:
                    kind = Kind.LONG;
                    break;
                default:
                    kind = null;
                    break;
            }
            if (kind != null && kind != Kind.HANDLE) {
                gboardAsked();
            }
            if (kind != null && duplicate(kind)) {
                return true;
            }
            boolean played = kind != null && playKind(context, kind, 100, snapshot);
            if (played) {
                if (kind != Kind.RELEASE && kind != Kind.HANDLE
                        && !silenced(snapshot, kind)) {
                    lastDownAt = SystemClock.uptimeMillis();
                }
                return true;
            }
            if (kind != null && kind != Kind.RELEASE && kind != Kind.HANDLE) {
                // No engine effect for this one (other phones): Gboard's click, and
                // our release click still follows it.
                boolean stock = view.performHapticFeedback(constant);
                if (stock && !silenced(snapshot, kind)) {
                    lastDownAt = SystemClock.uptimeMillis();
                }
                return stock;
            }
        } catch (Throwable failure) {
            logFailure("Honor haptics perform", failure);
        }
        return view.performHapticFeedback(constant);
    }

    private static long duplicateTouch = -1;
    private static long duplicateAt;
    private static Kind duplicateKind;

    /** Gboard can ask twice for one press (perform + custom path): play it once. */
    private static boolean duplicate(Kind kind) {
        long now = SystemClock.uptimeMillis();
        boolean duplicate = touchedAt == duplicateTouch && kind == duplicateKind
                && now - duplicateAt < 30;
        duplicateTouch = touchedAt;
        duplicateKind = kind;
        duplicateAt = now;
        return duplicate;
    }

    /** Records the key Gboard is about to play a custom-strength effect for. */
    public static void note(View view) {
        lastViewRef = view == null ? null : new WeakReference<>(view);
    }

    /**
     * Gboard's custom-vibration path; {@code strength} is its 0-100 slider. Returning
     * false lets the stock VibrationEffect code run unchanged.
     */
    public static boolean vibrate(int strength) {
        View view = lastViewRef == null ? null : lastViewRef.get();
        if (view == null) {
            return false;
        }
        try {
            Snapshot snapshot = GboardHonorHapticsSettings.readRuntime(view.getContext());
            if (snapshot == null || !snapshot.enabled) {
                return false;
            }
            int scale = Math.max(30, Math.min(100, strength <= 0 ? 70 : strength));
            Kind kind = classify(view, snapshot);
            gboardAsked();
            if (duplicate(kind)) {
                return true;
            }
            boolean played = playKind(view.getContext(), kind, scale, snapshot);
            if (played && !silenced(snapshot, kind)) {
                lastDownAt = SystemClock.uptimeMillis();
            }
            return played;
        } catch (Throwable failure) {
            logFailure("Honor haptics vibrate", failure);
            return false;
        }
    }

    /** Key let go: the "out" half of the key travel, only after a real press haptic. */
    private static void release(View key) {
        try {
            Context context = key.getContext();
            Snapshot snapshot = GboardHonorHapticsSettings.readRuntime(context);
            if (snapshot == null || !snapshot.enabled || !snapshot.release) {
                return;
            }
            long since = SystemClock.uptimeMillis() - lastDownAt;
            if (lastDownAt == 0 || since > 1500) {
                return; // No press haptic was played (vibration off).
            }
            lastDownAt = 0;
            String name = kindName(key);
            Kind kind = "space".equals(name) ? Kind.SPACE
                    : "delete".equals(name) ? Kind.DELETE
                    : "enter".equals(name) ? Kind.ENTER : null;
            if (kind != null && silenced(snapshot, kind)) {
                return; // Its press haptic is off: no out-click either.
            }
            // A very fast tap gets a slightly softer out-click so the pair does not blur.
            playKind(context, Kind.RELEASE, since < 45 ? 80 : 100, snapshot);
        } catch (Throwable failure) {
            logFailure("Honor haptics release", failure);
        }
    }

    private static Kind classify(View view, Snapshot snapshot) {
        long now = SystemClock.uptimeMillis();
        View touched = touchedKey();
        // The key this press went down on: a fresh touch, or still held (delete repeat).
        View key = view != null && view.getClass().getName().endsWith("SoftKeyView")
                ? view : null;
        if (key == null) {
            key = touched != null && (now - touchedAt < 250 || isHeld(touched))
                    ? touched : null;
        }
        if (key == null) {
            return Kind.KEY;
        }
        switch (kindName(key)) {
            case "space":
                return Kind.SPACE;
            case "delete":
                if (now - touchedAt > 380) {
                    return Kind.REPEAT;
                }
                checkEmpty(key, snapshot);
                return Kind.DELETE;
            case "enter":
                return Kind.ENTER;
            case "shift": {
                // Double tap = caps lock: a two-beat confirmation, counted per touch
                // because Gboard may ask twice for one press.
                if (touchedAt == shiftPressAt) {
                    return shiftKind;
                }
                boolean doubleTap = touchedAt - lastShiftAt < 350;
                lastShiftAt = doubleTap ? 0 : touchedAt;
                shiftPressAt = touchedAt;
                shiftKind = doubleTap ? Kind.CAPS : Kind.SHIFT;
                return shiftKind;
            }
            case "layout":
                return Kind.LAYOUT;
            default:
                return Kind.KEY;
        }
    }

    /** Plays one effect so the settings screen can preview it. */
    public static boolean preview(Context context, String which) {
        Snapshot snapshot = GboardHonorHapticsSettings.readRuntime(context);
        if (snapshot == null || !snapshot.enabled) {
            return false;
        }
        return playKind(context, previewKind(which), 100, snapshot);
    }

    /** Strength-slider preview with the value under the finger, before it is stored. */
    public static boolean previewStrength(Context context, int strength) {
        Snapshot snapshot = GboardHonorHapticsSettings.readRuntime(context);
        if (snapshot == null || !snapshot.enabled) {
            return false;
        }
        return playKind(context, Kind.KEY, 100, snapshot.withStrength(strength));
    }

    private static Kind previewKind(String which) {
        if (which == null) {
            return Kind.KEY;
        }
        switch (which) {
            case "space":
                return Kind.SPACE;
            case "delete":
                return Kind.DELETE;
            case "enter":
                return Kind.ENTER;
            case "out":
                return Kind.RELEASE;
            default:
                return Kind.KEY;
        }
    }

    private static boolean playKind(Context context, Kind kind, int scale,
            Snapshot snapshot) {
        if (silenced(snapshot, kind)) {
            return true; // Category off: handled by playing nothing.
        }
        if (kind == Kind.REPEAT) {
            return true; // Held delete ticks come from selection(), in every style.
        }
        if (snapshot.style == GboardHonorHapticsPolicy.STYLE_HONOR
                && honorNamedAvailable(context)
                && named(context, GboardHonorHapticsPolicy.namedEffect(kind))) {
            return true;
        }
        // Non-Honor phones: every key press plays exactly the delete key's effect.
        boolean press = kind != Kind.RELEASE && kind != Kind.HANDLE && kind != Kind.LONG;
        int[] effect = GboardHonorHapticsPolicy.waveform(
                press && !initWaveform(context) ? Kind.DELETE : kind,
                snapshot.style, snapshot.strength, scale);
        if (play(context, effect[0], effect[1], effect[2])) {
            return true;
        }
        // The engine may refuse negative drive: fall back to a soft positive tick.
        return effect[1] < 0
                && play(context, effect[0], Math.max(1, -effect[1] * 2 / 3), effect[2]);
    }

    // ---- Honor's custom waveform engine (HnHapticPlayer)

    private static boolean triedWaveform;
    private static Object player;
    private static Object attributes;
    private static Constructor<?> channelBuilderCtor;
    private static Constructor<?> waveCtor;
    private static Method setChannelId;
    private static Method addSlice;
    private static Method buildChannel;
    private static Method addChannel;
    private static Method setWave;
    private static Method playWave;

    private static synchronized boolean play(Context context, int duration, int intensity,
            int sharpness) {
        if (!initWaveform(context)) {
            return playStandard(context, duration, intensity, sharpness);
        }
        try {
            Object builder = channelBuilderCtor.newInstance();
            setChannelId.invoke(builder, CHANNEL);
            addSlice.invoke(builder, 0, TRANSIENT, duration, intensity, sharpness);
            Object wave = waveCtor.newInstance();
            addChannel.invoke(wave, buildChannel.invoke(builder));
            return Boolean.TRUE.equals(setWave.invoke(player, attributes, wave))
                    && (Integer) playWave.invoke(player, 0) >= 0;
        } catch (Throwable failure) {
            logFailure("Honor waveform play", failure);
            return false;
        }
    }

    /** Phones without an Honor engine: the same effect table, scaled by the slider. */
    private static boolean playStandard(Context context, int duration, int intensity,
            int sharpness) {
        if (context == null) {
            return false;
        }
        try {
            Vibrator vibrator = (Vibrator) context.getApplicationContext()
                    .getSystemService(Context.VIBRATOR_SERVICE);
            if (vibrator == null || !vibrator.hasVibrator()) {
                return false;
            }
            int strength = Math.max(1, Math.min(100, Math.abs(intensity)));
            if (Build.VERSION.SDK_INT >= 31 && vibrator.areAllPrimitivesSupported(
                    VibrationEffect.Composition.PRIMITIVE_CLICK,
                    VibrationEffect.Composition.PRIMITIVE_TICK,
                    VibrationEffect.Composition.PRIMITIVE_THUD)) {
                int primitive = intensity < 0 || (duration <= 3 && strength < 60)
                        ? VibrationEffect.Composition.PRIMITIVE_TICK
                        : duration >= 6 && sharpness <= 75
                        ? VibrationEffect.Composition.PRIMITIVE_THUD
                        : VibrationEffect.Composition.PRIMITIVE_CLICK;
                vibrator.vibrate(VibrationEffect.startComposition()
                        .addPrimitive(primitive, strength / 100f).compose());
            } else if (vibrator.hasAmplitudeControl()) {
                vibrator.vibrate(VibrationEffect.createOneShot(
                        duration * 3L, Math.max(1, strength * 255 / 100)));
            } else {
                // No amplitude control: pulse length is the only strength control.
                vibrator.vibrate(VibrationEffect.createOneShot(
                        Math.max(5, strength * 30 / 100), VibrationEffect.DEFAULT_AMPLITUDE));
            }
            return true;
        } catch (Throwable failure) {
            logFailure("Standard haptic play", failure);
            return false;
        }
    }

    private static synchronized boolean initWaveform(Context context) {
        if (triedWaveform) {
            return player != null;
        }
        if (context == null) {
            return false;
        }
        triedWaveform = true;
        try {
            Class<?> playerCls = Class.forName("com.hihonor.android.haptic.HnHapticPlayer");
            Class<?> attrsCls = Class.forName("com.hihonor.android.haptic.HnHapticAttributes");
            Class<?> waveCls = Class.forName("com.hihonor.android.haptic.HnHapticWave");
            Class<?> channelCls = Class.forName("com.hihonor.android.haptic.HnHapticChannel");
            Class<?> builderCls =
                    Class.forName("com.hihonor.android.haptic.HnHapticChannel$Builder");
            Class<?> intType = int.class;
            setChannelId = builderCls.getMethod("setChannelId", intType);
            addSlice = builderCls.getMethod("addSlice", intType, intType, intType, intType,
                    intType);
            buildChannel = builderCls.getMethod("build");
            addChannel = waveCls.getMethod("addHnHapticChannel", channelCls);
            setWave = playerCls.getMethod("setHapticWave", attrsCls, waveCls);
            playWave = playerCls.getMethod("play", intType);
            channelBuilderCtor = builderCls.getConstructor();
            waveCtor = waveCls.getConstructor();
            Object attrs = attrsCls.getConstructor().newInstance();
            attrsCls.getMethod("setUsage", intType).invoke(attrs, USAGE_GAME);
            attributes = attrs;
            player = playerCls.getConstructor(Context.class)
                    .newInstance(context.getApplicationContext());
        } catch (Throwable unavailable) {
            player = null;
            attributes = null;
        }
        return player != null;
    }

    private static void logFailure(String what, Throwable failure) {
        try {
            Log.w(TAG, what + " failed; stock haptics preserved", failure);
        } catch (Throwable ignored) {
            // Logging must never break typing.
        }
    }
}
