package app.fieldmeter.tools;

import android.view.HapticFeedbackConstants;
import app.fieldmeter.tools.MainActivity.Mode;

// After building the app, compile this test against build/classes and android-35/android.jar.
// Only the compiled app and test classes are needed at runtime.
public final class Haptics {
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    public static void main(String[] args) {
        for (Mode mode : Mode.values()) {
            check(!mode.allowsHaptics(true, false), "Microphone live in " + mode);
            check(!mode.allowsHaptics(false, true), "Vibration or G-force live in " + mode);
            boolean safe = mode == Mode.HOME || mode == Mode.LOG || mode == Mode.SENSORS
                || mode == Mode.SOUND || mode == Mode.MOTION || mode == Mode.SATELLITES || mode == Mode.LIGHT;
            check(mode.allowsHaptics(false, false) == safe, "Unexpected feedback policy for " + mode);
        }

        check(Haptic.SELECT.effect(23) == HapticFeedbackConstants.CLOCK_TICK, "Legacy selection");
        check(Haptic.SELECT.effect(34) == HapticFeedbackConstants.SEGMENT_TICK, "Selection");
        check(Haptic.ON.effect(33) == HapticFeedbackConstants.VIRTUAL_KEY, "Legacy switch");
        check(Haptic.ON.effect(34) == HapticFeedbackConstants.TOGGLE_ON, "Switch on");
        check(Haptic.OFF.effect(34) == HapticFeedbackConstants.TOGGLE_OFF, "Switch off");
        check(Haptic.CONFIRM.effect(29) == HapticFeedbackConstants.VIRTUAL_KEY, "Legacy confirmation");
        check(Haptic.CONFIRM.effect(30) == HapticFeedbackConstants.CONFIRM, "Confirmation");
        check(Haptic.REJECT.effect(30) == HapticFeedbackConstants.REJECT, "Rejection");
        System.out.println("Haptic policy and compatibility checks passed");
    }
}
