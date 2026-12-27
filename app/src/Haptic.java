package app.fieldmeter.tools;

import android.view.HapticFeedbackConstants;

enum Haptic {
    NONE, TAP, SELECT, ON, OFF, CONFIRM, REJECT;

    int effect(int sdk) {
        switch (this) {
            case SELECT:
                return sdk >= 34 ? HapticFeedbackConstants.SEGMENT_TICK : HapticFeedbackConstants.CLOCK_TICK;
            case ON:
                return sdk >= 34 ? HapticFeedbackConstants.TOGGLE_ON : HapticFeedbackConstants.VIRTUAL_KEY;
            case OFF:
                return sdk >= 34 ? HapticFeedbackConstants.TOGGLE_OFF : HapticFeedbackConstants.VIRTUAL_KEY;
            case CONFIRM:
                return sdk >= 30 ? HapticFeedbackConstants.CONFIRM : HapticFeedbackConstants.VIRTUAL_KEY;
            case REJECT:
                return sdk >= 30 ? HapticFeedbackConstants.REJECT : HapticFeedbackConstants.VIRTUAL_KEY;
            case TAP:
                return HapticFeedbackConstants.VIRTUAL_KEY;
            default:
                return HapticFeedbackConstants.NO_HAPTICS;
        }
    }
}
