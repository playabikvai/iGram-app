/*
 * Part of iGram's Liquidum port: NeoUI's critically damped GlassSpring (engine/glass_spring.dart; adapted from
 * Liquidum 1.1.0, MIT License, Copyright (c) 2026 Mohammed AL-Samarraie) as an Interpolator, for the Android
 * animators that present alerts, sheets and toasts.
 */
package org.telegram.ui.Components.liquidum;

import android.view.animation.Interpolator;

/**
 * A spring from 0 to 1 with UIKit's {@code response} (seconds) and damping ratio, sampled over a fixed duration. The
 * duration is where the spring has come within a tolerance of its target; the curve is scaled so that it ends on 1.
 * Underdamped springs overshoot as they do in NeoUI. Nothing is allocated when it is sampled.
 */
public final class NeoSpringInterpolator implements Interpolator {

    /** GlassAlert's presentation: critically damped, 2π / 22.9. */
    public static final double ALERT_RESPONSE = 2 * Math.PI / 22.9;
    /** GlassSheet's presentation and dismissal: critically damped, 2π / 18.1. */
    public static final double SHEET_RESPONSE = 2 * Math.PI / 18.1;
    /** GlassSheet's snap after a drag: 2π / 12.9 at 0.845. */
    public static final double SHEET_SNAP_RESPONSE = 2 * Math.PI / 12.9;
    public static final double SHEET_SNAP_DAMPING = 0.845;

    private final double omega;
    private final double zeta;
    private final double seconds;
    private final double end;

    public NeoSpringInterpolator(double response, double dampingRatio, long durationMs) {
        this.omega = 2 * Math.PI / response;
        this.zeta = dampingRatio;
        this.seconds = durationMs / 1000.0;
        this.end = raw(seconds);
    }

    /** How long a spring takes to come within {@code tolerance} of its target (a critically damped one). */
    public static long settleMs(double response, double tolerance) {
        final double w = 2 * Math.PI / response;
        double t = 0;
        while (t < 2.0) {
            t += 0.004;
            if ((1 + w * t) * Math.exp(-w * t) < tolerance) {
                break;
            }
        }
        return Math.round(t * 1000);
    }

    private double raw(double t) {
        if (zeta >= 1) {
            return 1 - (1 + omega * t) * Math.exp(-omega * t);
        }
        final double wd = omega * Math.sqrt(1 - zeta * zeta);
        final double e = Math.exp(-zeta * omega * t);
        return 1 - e * (Math.cos(wd * t) + zeta * omega / wd * Math.sin(wd * t));
    }

    @Override
    public float getInterpolation(float input) {
        if (input <= 0) {
            return 0;
        }
        if (input >= 1) {
            return 1;
        }
        return (float) (raw(input * seconds) / end);
    }
}
