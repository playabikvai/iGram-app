/*
 * iGram — Telegram-iOS design for Android. GPL-3.0 (see LICENSE).
 */
package ply.igram.design;

import android.os.Build;
import android.view.HapticFeedbackConstants;
import android.view.View;

import uz.unnarsx.cherrygram.core.configs.CherrygramChatsConfig;

/**
 * Light, iOS-like haptic ticks. Always goes through View.performHapticFeedback without
 * FLAG_IGNORE_GLOBAL_SETTING, so the system "touch feedback" switch is respected, and the
 * Cherrygram "disable vibration" option turns them off too.
 */
public final class IGramHaptics {

    private IGramHaptics() {
    }

    private static boolean disabled() {
        try {
            return CherrygramChatsConfig.INSTANCE.getDisableVibration();
        } catch (Throwable e) {
            return false;
        }
    }

    /** Selection change: tab switch, switch toggle, segmented control. */
    public static void selection(View view) {
        if (view == null || disabled()) {
            return;
        }
        try {
            view.performHapticFeedback(Build.VERSION.SDK_INT >= 34 ? HapticFeedbackConstants.SEGMENT_TICK : HapticFeedbackConstants.CLOCK_TICK);
        } catch (Throwable ignore) {
        }
    }

    /** A gesture crossed its commit threshold (full swipe). */
    public static void threshold(View view) {
        if (view == null || disabled()) {
            return;
        }
        try {
            view.performHapticFeedback(Build.VERSION.SDK_INT >= 34 ? HapticFeedbackConstants.GESTURE_THRESHOLD_ACTIVATE : HapticFeedbackConstants.KEYBOARD_TAP);
        } catch (Throwable ignore) {
        }
    }

    /** A gesture went back below its threshold. */
    public static void thresholdRelease(View view) {
        if (view == null || disabled()) {
            return;
        }
        try {
            view.performHapticFeedback(Build.VERSION.SDK_INT >= 34 ? HapticFeedbackConstants.GESTURE_THRESHOLD_DEACTIVATE : HapticFeedbackConstants.CLOCK_TICK);
        } catch (Throwable ignore) {
        }
    }
}
