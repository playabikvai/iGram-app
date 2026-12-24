/*
 * Part of iGram's Liquidum port: NeoUI's glass engine (adapted from Liquidum 1.1.0, MIT License,
 * Copyright (c) 2026 Mohammed AL-Samarraie), ported from engine/glass_render.dart (_GlassOptics).
 */
package org.telegram.ui.Components.liquidum;

/**
 * UIKit's inputs for glass of a style, by the short sides (points) of its smallest and its largest shape, as its glass
 * filter sets them (iOS 26.5). Mutable, so a drawable keeps one and refills it without allocating.
 */
public final class GlassOptics {

    public static final int STYLE_REGULAR = 0;
    public static final int STYLE_CLEAR = 1;

    public boolean clear;
    /** The inward refraction at the edge and the depth it reaches (points). */
    public double inner, innerHeight;
    /** How deep the frost reaches its full blur: the middle line. */
    public double frostDepth;
    /** The frost: the heavy blur's sigma and the light one's (points), and the power along which the light one fades. */
    public double heavySigma, lightSigma, frostRamp;

    private static final double HEAVY_SIGMA_62 = 2.9;
    private static final double CLEAR_HEAVY_SIGMA = 1.88;
    private static final double CLEAR_LIGHT_SIGMA = 0.30;
    private static final double CLEAR_RAMP = 1.30;
    private static final double LIGHT_SIGMA_62 = 0.46;
    private static final double RAMP_62 = 0.72;

    private static final double[][] HEAVY_SCALE = {{62, 1}, {64, 1.054}, {66, 1.11}, {70, 1.23}, {80, 1.46}, {90, 1.40}, {160, 3.51}};
    private static final double LIGHT_FIT_62 = 0.93;
    private static final double[][] LIGHT_FIT = {{62, 0.93}, {64, 0.95}, {66, 0.97}, {70, 1.00}, {80, 1.15}, {90, 1.36}, {160, 2.66}};
    private static final double[][] RAMP_SCALE = {{62, 1}, {66, 0.97}, {70, 0.88}, {80, 0.64}, {90, 0.48}, {160, 0.40}};

    // The shadow (points): offset, sigma, center and reach, as the bar's.
    public static final double SHADOW_OFFSET = 8;
    public static final double SHADOW_SIGMA = 16.4;
    public static final double SHADOW_CENTER = 0.85;
    public static final double SHADOW_REACH = 39.06;
    /** How far a popover's arrow reaches from its tip (points). */
    public static final double ARROW_REACH = 24;
    /** The rim's curvature, as the bar's platter's. */
    public static final double RIM_CURVATURE = 0.7;
    /** The widest light blur the frost pass draws in one pass (pixels of sigma). */
    public static final double SHADER_LIGHT_LIMIT = 2;
    /** Clear glass's face: fixed, whatever is behind it. */
    public static final float[] CLEAR_FACE = {0.075f, 1.15f, 0f, 1f};
    public static final double CLEAR_CHROMA = 1.06;

    public static final float[][] BLEED_LIGHT = {
        {0.586f, 0.423f, 0.100f, -0.030f},
        {0.146f, 0.748f, 0.092f, 0.054f},
        {0.143f, 0.394f, 0.540f, -0.008f},
    };
    public static final float BLEED_LIGHT_CAP = 0.948f;
    public static final float[][] BLEED_DARK = {
        {1.077f, 1.074f, 0.182f, -0.195f},
        {0.380f, 1.783f, 0.187f, -0.199f},
        {0.373f, 1.080f, 0.876f, -0.197f},
    };
    public static final float BLEED_DARK_CURVE = -2.072f;

    public GlassOptics set(double small, double large, int style) {
        clear = style == STYLE_CLEAR;
        inner = clear ? Math.min(small, 60) : Math.min(0.8 * small, 60);
        innerHeight = clear ? Math.min(0.36 * small, 20) : Math.min(0.25 * small, 20);
        frostDepth = Math.max(small / 2, 1.5);
        heavySigma = clear ? CLEAR_HEAVY_SIGMA : HEAVY_SIGMA_62 * byHeight(large, HEAVY_SCALE);
        if (clear) {
            lightSigma = CLEAR_LIGHT_SIGMA;
        } else if (large <= 62) {
            lightSigma = LIGHT_SIGMA_62;
        } else {
            final double f = byHeight(large, LIGHT_FIT);
            lightSigma = Math.sqrt(f * f - LIGHT_FIT_62 * LIGHT_FIT_62 + LIGHT_SIGMA_62 * LIGHT_SIGMA_62);
        }
        frostRamp = clear ? CLEAR_RAMP : RAMP_62 * byHeight(small, RAMP_SCALE);
        return this;
    }

    /** How much of large glass's bleed shows: none up to 64pt, then more with its height, faster in the dark appearance. */
    public static double bleedOpacity(double h, boolean dark) {
        return Math.max(0, Math.min(1, (Math.min(h, 160) - 64) / (dark ? 120 : 192)));
    }

    // A table's value at height h: linear between its points, and from 160pt on its last.
    private static double byHeight(double h, double[][] table) {
        final double h0 = table[0][0], f0 = table[0][1];
        final double hn = table[table.length - 1][0], fn = table[table.length - 1][1];
        if (h <= 62) {
            // The bar's own fit holds below: only the heavy blur follows the blur radius.
            return table == HEAVY_SCALE ? Math.max(4.0 / 3.0, radius(h)) / radius(62) : 1;
        }
        if (h <= h0) {
            return f0;
        }
        if (h >= hn) {
            return fn;
        }
        for (int i = 1; i < table.length; i++) {
            final double a = table[i - 1][0], fa = table[i - 1][1];
            final double b = table[i][0], fb = table[i][1];
            if (h <= b) {
                return fa + (fb - fa) * (h - a) / (b - a);
            }
        }
        return fn;
    }

    // UIKit's frost blur radius for glass h points tall.
    private static double radius(double h) {
        return (h / 2 + 4) / 21;
    }
}
