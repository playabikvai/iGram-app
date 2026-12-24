/*
 * Part of iGram's Liquidum port: NeoUI's glass engine (adapted from Liquidum 1.1.0, MIT License,
 * Copyright (c) 2026 Mohammed AL-Samarraie), ported from engine/glass_press.dart.
 */
package org.telegram.ui.Components.liquidum;

/**
 * UIKit's interactive glass press (_UIFlexInteraction, iOS 26.5): what a finger on glass does to it, by the glass's
 * size. The glass swells by lift points along its long side on the liquid lens's lift spring and springs back on
 * release with the variant's scale spring. While pressed, a wash lightens it and a glow 1.5 times its short side
 * across (at most 160pt) brightens it under the finger. Dragging stretches the glass toward the finger, keeping its
 * area, and moves it a little that way. All lengths in points (dp). No allocation per tick.
 */
public final class GlassPress {

    private static final double ULTRA_SMALL_LENGTH = 115;
    private static final double SMALL_K = 246.74, SMALL_D = 11.78;
    private static final double LARGE_K = 304.62, LARGE_D = 20.94;
    private static final double LIFT_K = 541.54, LIFT_D = 29.09;
    private static final double RISE_R = GlassSpring.responseOf(LIFT_K), RISE_Z = GlassSpring.ratioOf(LIFT_K, LIFT_D);
    private static final double PRESS_RISE_R = 0.095, PRESS_RISE_Z = 1.0;
    private static final double PRESS_FALL_R = 0.499, PRESS_FALL_Z = 1.0;
    private static final double SPREAD_R = 0.53, SPREAD_Z = 0.96;
    private static final double STRETCH_LIMIT = 0.1;
    private static final double STRETCH_SQUARE = 20000;
    private static final double DRIFT_PER_POINT = 0.025;
    private static final double DRIFT_LIMIT = 3;

    private final GlassSpring swell = GlassSpring.physical(1, LIFT_K, LIFT_D, 1, 1e-4);
    private final GlassSpring press = new GlassSpring(PRESS_RISE_R, PRESS_RISE_Z, 0, 1e-3);
    private final GlassSpring spread = new GlassSpring(SPREAD_R, SPREAD_Z, 0, 1e-3);
    private final GlassSpring stretch = new GlassSpring(0.4, 0.375, 0, 1e-4);
    private final GlassSpring driftX = new GlassSpring(0.4, 0.375, 0, 1e-2);
    private final GlassSpring driftY = new GlassSpring(0.4, 0.375, 0, 1e-2);

    private double alongX = 1, alongY = 0;
    private double width, height;
    private boolean touching;
    private double touchX, touchY, startX, startY;
    private boolean hasGlow;
    private double glowX, glowY;
    private double now = Double.NaN;

    public static double largeness(double w, double h) {
        final double longest = Math.max(w, h), shortest = Math.min(w, h);
        return longest <= ULTRA_SMALL_LENGTH ? 0 : Math.max(0, Math.min(1, (shortest - 44) / 116));
    }

    private static boolean ultraSmall(double w, double h) {
        return Math.max(w, h) <= ULTRA_SMALL_LENGTH;
    }

    /** The swell (points) for glass of this size. */
    public static double lift(double w, double h) {
        return 16 - 12 * largeness(w, h);
    }

    public static double glowOpacity(double w, double h) {
        return ultraSmall(w, h) ? 1 : 0.3 - 0.1 * largeness(w, h);
    }

    public static double washOpacity(double w, double h) {
        return ultraSmall(w, h) ? 1 : 1 - largeness(w, h);
    }

    public void setSize(double w, double h) {
        width = w;
        height = h;
    }

    public boolean isPressed() {
        return touching;
    }

    public boolean isActive() {
        return touching || !swell.isSettled() || !press.isSettled() || !spread.isSettled()
            || !stretch.isSettled() || !driftX.isSettled() || !driftY.isSettled();
    }

    private double swollen() {
        final double longest = Math.max(width, height);
        return longest <= 0 ? 1 : (longest + lift(width, height)) / longest;
    }

    /** A finger came down at (x, y), glass coordinates in points. */
    public void down(double x, double y) {
        touching = true;
        touchX = startX = glowX = x;
        touchY = startY = glowY = y;
        hasGlow = true;
        spread.snap(0);
        swell.configure(RISE_R, RISE_Z);
        swell.target = swollen();
        press.configure(PRESS_RISE_R, PRESS_RISE_Z);
        press.target = 1;
        aim();
    }

    public void move(double x, double y) {
        if (!touching) {
            return;
        }
        touchX = x;
        touchY = y;
        aim();
    }

    /** The finger left (or the press was cancelled). */
    public void up() {
        if (!touching) {
            return;
        }
        touching = false;
        final double t = largeness(width, height);
        final double k = SMALL_K + (LARGE_K - SMALL_K) * t;
        final double d = SMALL_D + (LARGE_D - SMALL_D) * t;
        final double r = GlassSpring.responseOf(k), z = GlassSpring.ratioOf(k, d);
        swell.configure(r, z);
        swell.target = 1;
        stretch.configure(r, z);
        stretch.target = 0;
        driftX.configure(r, z);
        driftX.target = 0;
        driftY.configure(r, z);
        driftY.target = 0;
        press.configure(PRESS_FALL_R, PRESS_FALL_Z);
        press.target = 0;
        spread.target = 3;
    }

    private void aim() {
        glowX = Math.max(0, Math.min(width, touchX));
        glowY = Math.max(0, Math.min(height, touchY));
        final boolean inside = touchX >= 0 && touchY >= 0 && touchX < width && touchY < height;
        spread.target = inside ? 0 : 1;
        final double mx = touchX - startX, my = touchY - startY;
        final double d = Math.sqrt(mx * mx + my * my);
        if (d > 1e-3) {
            alongX = mx / d;
            alongY = my / d;
        }
        stretch.target = STRETCH_LIMIT * tanh(d * d / STRETCH_SQUARE);
        final double drift = Math.min(DRIFT_PER_POINT * d, DRIFT_LIMIT);
        driftX.target = alongX * drift;
        driftY.target = alongY * drift;
    }

    private static double tanh(double x) {
        final double e = Math.exp(-2 * x);
        return (1 - e) / (1 + e);
    }

    /** Advances the springs to now (seconds); false once all is still. */
    public boolean tick(double nowTime) {
        final double dt = Double.isNaN(now) ? 0 : Math.max(0, Math.min(0.1, nowTime - now));
        now = nowTime;
        final int slices = Math.max(1, (int) Math.ceil(dt / 0.004));
        for (int i = 0; i < slices; i++) {
            final double h = dt / slices;
            swell.step(h);
            press.step(h);
            spread.step(h);
            stretch.step(h);
            driftX.step(h);
            driftY.step(h);
        }
        if (!isActive()) {
            now = Double.NaN;
            return false;
        }
        return true;
    }

    public float scaleX() {
        final double a = alongX * alongX - alongY * alongY;
        return (float) (swell.value * Math.pow(1 + stretch.value, a));
    }

    public float scaleY() {
        final double a = alongX * alongX - alongY * alongY;
        return (float) (swell.value * Math.pow(1 + stretch.value, -a));
    }

    public float driftX() {
        return (float) driftX.value;
    }

    public float driftY() {
        return (float) driftY.value;
    }

    public boolean isIdentity() {
        return swell.value == 1 && stretch.value == 0 && driftX.value == 0 && driftY.value == 0;
    }

    /** How pressed the glass is (0 to 1): its wash and glow follow. */
    public float amount() {
        return (float) Math.max(0, Math.min(1, press.value));
    }

    public float wash() {
        return (float) (washOpacity(width, height) * amount());
    }

    public boolean hasGlow() {
        return hasGlow;
    }

    public float glowX() {
        return (float) glowX;
    }

    public float glowY() {
        return (float) glowY;
    }

    /** The glow's diameter (points). */
    public float glowSize() {
        return (float) (Math.min(1.5 * Math.min(width, height), 160) * (1 + spread.value));
    }

    /** The glow's gaussian sigma (points). */
    public float glowSigma() {
        return (float) Math.min(0.75 * Math.min(width, height), 80);
    }

    public float glowAlpha() {
        return (float) (glowOpacity(width, height) * amount() * (1 - Math.max(0, Math.min(1, spread.value)) / 2));
    }

    /**
     * The shader's glow uniform (glass_render.dart): center in pixels, 1 / (2 variance), peak alpha; {@code k} pixels
     * per point, the glass's origin at (originX, originY) pixels. Writes into out[0..3].
     */
    public void glowUniform(float k, float originX, float originY, float[] out) {
        if (!hasGlow || glowAlpha() <= 0) {
            out[0] = out[1] = out[2] = out[3] = 0;
            return;
        }
        final double r = k * glowSize() / 2;
        final double sigma = k * glowSigma();
        final double peak = 1 - Math.exp(-r * r / (2 * sigma * sigma));
        final double variance = r * r / (2 * peak);
        out[0] = originX + glowX() * k;
        out[1] = originY + glowY() * k;
        out[2] = (float) (1 / (2 * variance));
        out[3] = (float) (glowAlpha() * peak);
    }
}
