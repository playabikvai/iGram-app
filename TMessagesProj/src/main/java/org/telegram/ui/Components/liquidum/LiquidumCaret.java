/*
 * Part of iGram's Liquidum port: NeoUI's field cursor (search_bar.dart, glass_alert.dart: cursorWidth 2,
 * cursorRadius 1, cursorOpacityAnimates: true, i.e. Flutter's iOS caret, which fades in and out on UIKit's keyframes).
 */
package org.telegram.ui.Components.liquidum;

import android.os.SystemClock;

/**
 * The iOS caret NeoUI's fields use: 2pt wide, its ends rounded by 1pt, blinking with a period of 1s on Flutter's
 * _DiscreteKeyFrameSimulation.iOSBlinkingCaret keyframes (solid for half a second, then a fade out and in in quarter
 * steps of 37.5ms). Solid again from any edit or move. Stateless helpers: no allocation.
 */
public final class LiquidumCaret {

    private LiquidumCaret() {
    }

    /** The caret's width and corner radius, in points (dp). */
    public static final float WIDTH = 2f;
    public static final float RADIUS = 1f;

    /** iOSBlinkingCaret's keyframes: time (seconds of the 1s period) and opacity. */
    private static final float[] TIMES = {0f, 0.5f, 0.5375f, 0.575f, 0.6125f, 0.65f, 0.85f, 0.8875f, 0.925f, 0.9625f, 1f};
    private static final float[] VALUES = {1f, 1f, 0.75f, 0.5f, 0.25f, 0f, 0f, 0.25f, 0.5f, 0.75f, 1f};
    private static final long PERIOD_MS = 1000;

    /** The caret's opacity {@code sinceResetMs} after the last edit or move. */
    public static float alpha(long sinceResetMs) {
        if (sinceResetMs < 0) {
            return 1f;
        }
        final float t = (sinceResetMs % PERIOD_MS) / 1000f;
        float value = VALUES[0];
        for (int i = 0; i < TIMES.length; i++) {
            if (t >= TIMES[i]) {
                value = VALUES[i];
            } else {
                break;
            }
        }
        return value;
    }

    /** How long until the opacity next changes (ms), to post one invalidate then rather than draw every frame. */
    public static long nextChangeIn(long sinceResetMs) {
        if (sinceResetMs < 0) {
            return 16;
        }
        final long inPeriod = sinceResetMs % PERIOD_MS;
        for (int i = 0; i < TIMES.length; i++) {
            final long at = (long) Math.ceil(TIMES[i] * 1000);
            if (at > inPeriod && (i == 0 || VALUES[i] != VALUES[i - 1])) {
                return Math.max(1, at - inPeriod);
            }
        }
        return Math.max(1, PERIOD_MS - inPeriod);
    }

    public static long now() {
        return SystemClock.uptimeMillis();
    }
}
