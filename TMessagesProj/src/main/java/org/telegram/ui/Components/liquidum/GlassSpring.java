/*
 * Part of iGram's Liquidum port: NeoUI's glass engine (adapted from Liquidum 1.1.0,
 * https://github.com/mohamedalsamrai/liquidum, Copyright (c) 2026 Mohammed AL-Samarraie,
 * MIT License), ported line by line from packages/flutter/neoui/lib/src/engine/tab_bar/spring.dart.
 */
package org.telegram.ui.Components.liquidum;

/**
 * A damped harmonic oscillator, stepped with its exact solution so that the motion does not depend on the frame rate.
 * Configured the way UIKit describes springs: {@code response} is the period of the undamped oscillation in seconds,
 * and {@code dampingRatio} is 1 for critical damping and less than 1 for a spring that overshoots.
 * No allocation per step.
 */
public final class GlassSpring {

    public double response;
    public double dampingRatio;
    /** How close to target, in the units of value, counts as settled. */
    public final double tolerance;

    public double value;
    public double target;
    /** In units of value per second. */
    public double velocity;

    public GlassSpring(double response, double dampingRatio) {
        this(response, dampingRatio, 0, 1e-3);
    }

    public GlassSpring(double response, double dampingRatio, double value, double tolerance) {
        this.response = response;
        this.dampingRatio = dampingRatio;
        this.value = value;
        this.target = value;
        this.tolerance = tolerance;
    }

    /** A spring given as mass, stiffness and damping, like CASpringAnimation on iOS. */
    public static GlassSpring physical(double mass, double stiffness, double damping, double value, double tolerance) {
        return new GlassSpring(
            2 * Math.PI / Math.sqrt(stiffness / mass),
            damping / (2 * Math.sqrt(stiffness * mass)),
            value, tolerance);
    }

    /** UIKit's (stiffness, damping) with mass 1, as {response, dampingRatio}. */
    public static double responseOf(double stiffness) {
        return 2 * Math.PI / Math.sqrt(stiffness);
    }

    public static double ratioOf(double stiffness, double damping) {
        return damping / (2 * Math.sqrt(stiffness));
    }

    public boolean isSettled() {
        return Math.abs(value - target) <= tolerance && Math.abs(velocity) <= tolerance * 10;
    }

    /** Changes response and dampingRatio without disturbing the motion. */
    public void configure(double response, double dampingRatio) {
        this.response = response;
        this.dampingRatio = dampingRatio;
    }

    /** Jumps to {@code to} and stops there. */
    public void snap(double to) {
        value = to;
        target = to;
        velocity = 0;
    }

    /** Advances the motion by dt seconds. */
    public void step(double dt) {
        if (dt <= 0) {
            return;
        }
        if (isSettled()) {
            value = target;
            velocity = 0;
            return;
        }
        final double w = 2 * Math.PI / response;
        final double z = dampingRatio;
        final double x0 = value - target;
        final double v0 = velocity;
        double x, v;
        if (Math.abs(z - 1) < 1e-4) {
            // Critically damped (UIKit's settings land within rounding of 1).
            final double decay = Math.exp(-w * dt);
            final double b = v0 + w * x0;
            x = (x0 + b * dt) * decay;
            v = (b - w * (x0 + b * dt)) * decay;
        } else if (z < 1) {
            final double wd = w * Math.sqrt(1 - z * z);
            final double decay = Math.exp(-z * w * dt);
            final double c = Math.cos(wd * dt), s = Math.sin(wd * dt);
            final double b = (v0 + z * w * x0) / wd;
            x = decay * (x0 * c + b * s);
            v = decay * (-z * w * (x0 * c + b * s) + wd * (b * c - x0 * s));
        } else {
            final double r = w * Math.sqrt(z * z - 1);
            final double r1 = -z * w + r, r2 = -z * w - r;
            final double c2 = (v0 - r1 * x0) / (r2 - r1);
            final double c1 = x0 - c2;
            final double e1 = Math.exp(r1 * dt), e2 = Math.exp(r2 * dt);
            x = c1 * e1 + c2 * e2;
            v = c1 * r1 * e1 + c2 * r2 * e2;
        }
        value = target + x;
        velocity = v;
    }

    /** Steps in slices of at most 4ms, as NeoUI steps its springs. */
    public void stepSliced(double dt) {
        if (dt <= 0) {
            return;
        }
        final int slices = Math.max(1, (int) Math.ceil(dt / 0.004));
        final double h = dt / slices;
        for (int i = 0; i < slices; i++) {
            step(h);
        }
    }
}
