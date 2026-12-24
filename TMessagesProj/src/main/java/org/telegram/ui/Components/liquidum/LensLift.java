/*
 * Part of iGram's Liquidum port: NeoUI's glass engine (adapted from Liquidum 1.1.0, MIT License,
 * Copyright (c) 2026 Mohammed AL-Samarraie), ported from engine/lens/lens_physics.dart.
 */
package org.telegram.ui.Components.liquidum;

/**
 * The lift of a liquid lens under a finger (UIKit's _UILiquidLensView small and large settings, iOS 26.5): a frame
 * after a touch the lens lifts into clear glass on its variant's lift spring, holds while the finger does, and falls
 * back on its unlift spring once the finger leaves; a quick tap keeps it lifted for hangTime after the touch.
 * Times are seconds on one clock (the frame clock given to tick). Up to four pending touches, no allocation per tick.
 */
public final class LensLift {

    public static final int SMALL = 0;
    public static final int LARGE = 1;

    /** How long a quick tap keeps the bar's lens lifted after the finger leaves. */
    public static final double DEFAULT_HANG_TIME = 0.22;
    /** UIKit starts the lift a frame after the touch. */
    public static final double LIFT_DELAY = 0.015;

    private static final double SMALL_LIFT_R = GlassSpring.responseOf(541.54208), SMALL_LIFT_Z = GlassSpring.ratioOf(541.54208, 29.088821);
    private static final double SMALL_UNLIFT_R = GlassSpring.responseOf(157.91367), SMALL_UNLIFT_Z = GlassSpring.ratioOf(157.91367, 17.592919);
    private static final double LARGE_LIFT_R = GlassSpring.responseOf(631.654682), LARGE_LIFT_Z = GlassSpring.ratioOf(631.654682, 50.265482);
    private static final double HANG_GROWTH_R = GlassSpring.responseOf(157.91367), HANG_GROWTH_Z = 1.0;

    public final int variant;
    public final double hangTime;
    public final double minimumLift;
    private final double liftR, liftZ, unliftR, unliftZ;

    /** Reduce Motion, as UIKit honors it: the lens does not lift. */
    public boolean reduceMotion;

    private final GlassSpring lift = new GlassSpring(0.25, 1, 0, 1e-4);
    private final GlassSpring growth = new GlassSpring(0.25, 1, 0, 1e-4);

    private boolean down;
    private double pressTime = Double.NaN;
    private double hangUntil = Double.NEGATIVE_INFINITY;
    private double now = Double.NaN;

    private final boolean[] pendingDown = new boolean[4];
    private final double[] pendingTime = new double[4];
    private int pendingCount;

    public LensLift(int variant) {
        this(variant, DEFAULT_HANG_TIME, 0);
    }

    public LensLift(int variant, double hangTime, double minimumLift) {
        this.variant = variant;
        this.hangTime = hangTime;
        this.minimumLift = minimumLift;
        if (variant == SMALL) {
            liftR = SMALL_LIFT_R; liftZ = SMALL_LIFT_Z; unliftR = SMALL_UNLIFT_R; unliftZ = SMALL_UNLIFT_Z;
        } else {
            liftR = LARGE_LIFT_R; liftZ = LARGE_LIFT_Z; unliftR = LARGE_LIFT_R; unliftZ = LARGE_LIFT_Z;
        }
        lift.configure(liftR, liftZ);
        growth.configure(liftR, liftZ);
    }

    /** A lift on springs of its own: (stiffness, damping) with mass 1, as UIKit's controls set them (the switch's). */
    public LensLift(double liftStiffness, double liftDamping, double unliftStiffness, double unliftDamping, double hangTime, double minimumLift) {
        this.variant = SMALL;
        this.hangTime = hangTime;
        this.minimumLift = minimumLift;
        liftR = GlassSpring.responseOf(liftStiffness);
        liftZ = GlassSpring.ratioOf(liftStiffness, liftDamping);
        unliftR = GlassSpring.responseOf(unliftStiffness);
        unliftZ = GlassSpring.ratioOf(unliftStiffness, unliftDamping);
        lift.configure(liftR, liftZ);
        growth.configure(liftR, liftZ);
    }

    public boolean isPressed() {
        return down;
    }

    /** The lift progress, 0 (resting) to 1 (lifted). */
    public float lift() {
        return (float) Math.max(0, Math.min(1, lift.value));
    }

    /** How far the lens's bounds have grown toward their lifted size (a little below 0 as the unlift undershoots). */
    public float growth() {
        return (float) growth.value;
    }

    public boolean isActive() {
        return down || pendingCount > 0 || (Double.isNaN(now) ? false : now < hangUntil) || !lift.isSettled() || !growth.isSettled();
    }

    /** A finger came down, at time (seconds) or NaN for the next tick. */
    public void down(double time) {
        push(true, time);
    }

    public void up(double time) {
        push(false, time);
    }

    private void push(boolean isDown, double time) {
        if (pendingCount == pendingDown.length) {
            // keep the latest: drop the oldest
            System.arraycopy(pendingDown, 1, pendingDown, 0, pendingCount - 1);
            System.arraycopy(pendingTime, 1, pendingTime, 0, pendingCount - 1);
            pendingCount--;
        }
        pendingDown[pendingCount] = isDown;
        pendingTime[pendingCount] = time;
        pendingCount++;
    }

    /** Advances the lift to now (seconds). Returns whether anything is still moving. */
    public boolean tick(double nowTime) {
        final double start = Double.isNaN(now) ? nowTime : now;
        double t = start;
        for (int i = 0; i < pendingCount; i++) {
            final double time = Double.isNaN(pendingTime[i]) ? nowTime : pendingTime[i];
            final double at = Math.max(t, Math.min(nowTime, time));
            advance(t, at);
            apply(pendingDown[i], at);
            t = at;
        }
        pendingCount = 0;
        advance(t, nowTime);
        now = nowTime;
        return isActive();
    }

    private void apply(boolean isDown, double t) {
        if (isDown) {
            down = true;
            pressTime = t;
            hangUntil = Double.NEGATIVE_INFINITY;
        } else if (down) {
            down = false;
            final double pt = Double.isNaN(pressTime) ? t : pressTime;
            final double held = t - pt;
            hangUntil = Math.max(held < hangTime ? t + hangTime : t, pt + minimumLift);
        }
    }

    // Steps from t0 to t1, splitting where the lift starts and where the hang ends.
    private void advance(double t0, double t1) {
        if (t1 <= t0) {
            return;
        }
        double s1 = Double.NaN, s2 = Double.NaN;
        if (!Double.isNaN(pressTime) && down) {
            s1 = pressTime + LIFT_DELAY;
        }
        if (!down) {
            s2 = hangUntil;
        }
        if (!(s1 > t0 && s1 < t1)) s1 = Double.NaN;
        if (!(s2 > t0 && s2 < t1)) s2 = Double.NaN;
        if (!Double.isNaN(s1) && !Double.isNaN(s2) && s2 < s1) {
            final double tmp = s1; s1 = s2; s2 = tmp;
        }
        double a = t0;
        if (!Double.isNaN(s1)) { step(a, s1 - a); a = s1; }
        if (!Double.isNaN(s2)) { step(a, s2 - a); a = s2; }
        step(a, t1 - a);
    }

    private void step(double t, double dt) {
        final double since = Double.isNaN(pressTime) ? Double.POSITIVE_INFINITY : t - pressTime;
        final boolean hanging = !down && t < hangUntil;
        final boolean lifted = !reduceMotion && ((down && since >= LIFT_DELAY) || hanging);
        final double target = lifted ? 1 : (down ? lift.target : 0);
        final double r = target > 0.5 ? liftR : unliftR;
        final double z = target > 0.5 ? liftZ : unliftZ;
        lift.configure(r, z);
        lift.target = target;
        growth.configure(hanging ? HANG_GROWTH_R : r, hanging ? HANG_GROWTH_Z : z);
        growth.target = target;
        final int slices = Math.max(1, (int) Math.ceil(dt / 0.004));
        for (int i = 0; i < slices; i++) {
            lift.step(dt / slices);
            growth.step(dt / slices);
        }
    }
}
