/*
 * Part of iGram's Liquidum port: NeoUI's glass engine (adapted from Liquidum 1.1.0, MIT License,
 * Copyright (c) 2026 Mohammed AL-Samarraie), ported from engine/lens/lens_flex.dart.
 */
package org.telegram.ui.Components.liquidum;

/**
 * UIKit's liquid lens as a soft body: the flex of the tab bar's lens, the switch's and slider's thumbs and the
 * segmented control's selection as they move (iOS 26.5). Every change in the lens's velocity on screen, smoothed over
 * 20ms, kicks one state m, which springs back on UIKit's loupe flex spring (157.9/25.13). m within ±0.46 sets the
 * lens's scale and drift: x scales by 1 + 0.6m, the lens drifts driftPerState·m points against the motion; y scales by
 * 1 - m while m is small, flattening at most 40% and bulging at most 28%. The result eases in on a slightly overdamped
 * spring.
 */
public final class LensFlex {

    public static final double GAIN = 0.0173;
    public static final double SMOOTHING = 0.02;
    public static final double LIMIT = 0.46;
    public static final double SCALE_X = 0.6;
    public static final double FLATTEN_KNEE = 0.3;
    public static final double FLATTEN_LIMIT = 0.4;
    public static final double BULGE_LIMIT = 0.28;
    /** The drift per unit of m per point of the lens's width: the bar's -14.8 for a 92.5pt pill. */
    public static final double DRIFT_PER_WIDTH = -0.16;
    public static final double EASE_RESPONSE = 0.314, EASE_RATIO = 1.15;

    /** Points of drift per unit of m, against the motion. The tab bar's lens drifts -14.8. */
    public double driftPerState;

    private final GlassSpring state = GlassSpring.physical(1, 157.91367, 25.132741, 0, 1e-5);
    private final GlassSpring x = new GlassSpring(EASE_RESPONSE, EASE_RATIO, 1, 1e-5);
    private final GlassSpring y = new GlassSpring(EASE_RESPONSE, EASE_RATIO, 1, 1e-5);
    private final GlassSpring shift = new GlassSpring(EASE_RESPONSE, EASE_RATIO, 0, 1e-3);
    private double smoothedVelocity;
    private double kicked;

    public LensFlex(double driftPerState) {
        this.driftPerState = driftPerState;
    }

    public static LensFlex forWidth(double width) {
        return new LensFlex(width * DRIFT_PER_WIDTH);
    }

    public boolean isSettled() {
        return state.isSettled() && x.isSettled() && y.isSettled() && shift.isSettled();
    }

    public double state() {
        return state.value;
    }

    public float scaleX() {
        return (float) x.value;
    }

    public float scaleY() {
        return (float) y.value;
    }

    public float drift() {
        return (float) shift.value;
    }

    /** Sets the scale's and drift's targets from the state: once per frame, before its springs are stepped. */
    public void aim() {
        final double m = Math.max(-LIMIT, Math.min(LIMIT, state.value));
        state.target = 0;
        x.configure(EASE_RESPONSE, EASE_RATIO);
        x.target = 1 + SCALE_X * m;
        y.configure(EASE_RESPONSE, EASE_RATIO);
        y.target = m >= 0 ? 1 - flatten(m) : 1 + BULGE_LIMIT * tanh(-m / BULGE_LIMIT);
        shift.configure(EASE_RESPONSE, EASE_RATIO);
        shift.target = driftPerState * m;
    }

    /** Feeds the lens's velocity on screen (points per second) over a step of dt seconds, after the springs stepped by it. */
    public void kick(double velocity, double dt, boolean reduceMotion) {
        smoothedVelocity += (velocity - smoothedVelocity) * (1 - Math.exp(-dt / SMOOTHING));
        final double v = smoothedVelocity;
        if (!reduceMotion) {
            state.velocity += GAIN * (v - kicked);
        }
        kicked = v;
    }

    /** Advances the flex by dt seconds under a lens moving at velocity (points per second), in slices of at most 4ms. */
    public void advance(double dt, double velocity, boolean reduceMotion) {
        if (dt <= 0) {
            return;
        }
        aim();
        final int slices = Math.max(1, (int) Math.ceil(dt / 0.004));
        final double h = dt / slices;
        for (int i = 0; i < slices; i++) {
            state.step(h);
            x.step(h);
            y.step(h);
            shift.step(h);
            kick(velocity, h, reduceMotion);
        }
    }

    /** Snaps it at rest. */
    public void reset() {
        state.snap(0);
        x.snap(1);
        y.snap(1);
        shift.snap(0);
        smoothedVelocity = 0;
        kicked = 0;
    }

    private static double flatten(double m) {
        if (m <= FLATTEN_KNEE) {
            return m;
        }
        final double room = FLATTEN_LIMIT - FLATTEN_KNEE;
        return FLATTEN_KNEE + room * tanh((m - FLATTEN_KNEE) / room);
    }

    static double tanh(double v) {
        if (v > 20) return 1;
        if (v < -20) return -1;
        final double e = Math.exp(2 * v);
        return (e - 1) / (e + 1);
    }
}
