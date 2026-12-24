/*
 * Part of iGram's Liquidum port: NeoUI's glass engine (adapted from Liquidum 1.1.0, MIT License,
 * Copyright (c) 2026 Mohammed AL-Samarraie), ported from engine/tab_bar/tint.dart.
 */
package org.telegram.ui.Components.liquidum;

import android.graphics.Color;

/**
 * UIKit's tinted glass (UIGlassEffect.tintColor), as measured on iOS 26.5: a color matrix over the glass that takes its
 * luma L to dark + (bright - dark) * L, mixed in at the tint's alpha. In the light appearance bright is the tint itself;
 * dark is a deeper, more saturated version of it, read from UIKit for a grid of tints and interpolated between them.
 * Exact grays UIKit treats apart: 0.95 of the gray over black glass, and 0.1 + 0.9 of it over white.
 */
public final class GlassTint {

    /** The tint's color over black glass (r, g, b) and over white glass (r, g, b). */
    public final float[] dark = new float[3];
    public final float[] bright = new float[3];
    /** How much of the tinted glass shows over the plain glass. */
    public float alpha;

    private static final double[] LEVELS = {0, 32 / 255.0, 64 / 255.0, 96 / 255.0, 128 / 255.0, 159 / 255.0, 191 / 255.0, 223 / 255.0, 1};

    // scratch, so set() allocates nothing (main thread only)
    private static final double[] T = new double[3];
    private static final int[] ORDER = new int[3];
    private static final int[] CELL = new int[3];
    private static final double[] FRACTION = new double[3];
    private static final int[] STEPS = new int[3];
    private static final double[] SORTED = new double[6];
    private static final double[] OUT = new double[6];
    private static final int[] CORNER = new int[3];

    public boolean isNone() {
        return alpha <= 0;
    }

    /** No tint. */
    public GlassTint setNone() {
        alpha = 0;
        dark[0] = dark[1] = dark[2] = 0;
        bright[0] = bright[1] = bright[2] = 0;
        return this;
    }

    /** color's tint (ARGB), in the light or dark appearance. */
    public GlassTint set(int color, boolean darkAppearance) {
        final int a = Color.alpha(color);
        if (a == 0) {
            return setNone();
        }
        alpha = a / 255f;
        T[0] = Color.red(color) / 255.0;
        T[1] = Color.green(color) / 255.0;
        T[2] = Color.blue(color) / 255.0;
        if (T[0] == T[1] && T[1] == T[2]) {
            final float v = (float) T[0];
            dark[0] = dark[1] = dark[2] = 0.95f * v;
            bright[0] = bright[1] = bright[2] = 0.1f + 0.9f * v;
            return this;
        }
        final float[] table = darkAppearance ? GlassTintTable.DARK : GlassTintTable.LIGHT;
        final int stride = darkAppearance ? 6 : 3;
        interpolate(table, stride);
        for (int c = 0; c < 3; c++) {
            dark[c] = (float) OUT[c];
            bright[c] = darkAppearance ? (float) OUT[3 + c] : (float) T[c];
        }
        return this;
    }

    /** color as it is: over black glass and white glass alike. */
    public GlassTint paint(int color) {
        final int a = Color.alpha(color);
        if (a == 0) {
            return setNone();
        }
        alpha = a / 255f;
        dark[0] = bright[0] = Color.red(color) / 255f;
        dark[1] = bright[1] = Color.green(color) / 255f;
        dark[2] = bright[2] = Color.blue(color) / 255f;
        return this;
    }

    private static int entry(int i, int j, int k) {
        return i * (i + 1) * (i + 2) / 6 + j * (j + 1) / 2 + k;
    }

    // Tetrahedral interpolation of the table at T: over the sorted channels, raising first the one furthest into its
    // cell. Writes the table's values for T's channels in their own order into OUT.
    private static void interpolate(float[] table, int stride) {
        // order: channels by value, largest first (stable)
        ORDER[0] = 0; ORDER[1] = 1; ORDER[2] = 2;
        sortDesc(ORDER, T);
        for (int n = 0; n < 3; n++) {
            final double v = Math.max(0, Math.min(1, T[ORDER[n]]));
            int i = 0;
            while (i < 7 && v > LEVELS[i + 1]) {
                i++;
            }
            CELL[n] = i;
            FRACTION[n] = (v - LEVELS[i]) / (LEVELS[i + 1] - LEVELS[i]);
        }
        STEPS[0] = 0; STEPS[1] = 1; STEPS[2] = 2;
        sortDesc(STEPS, FRACTION);
        for (int c = 0; c < stride; c++) {
            SORTED[c] = 0;
        }
        CORNER[0] = CELL[0]; CORNER[1] = CELL[1]; CORNER[2] = CELL[2];
        add(table, stride, 1 - FRACTION[STEPS[0]]);
        for (int s = 0; s < 3; s++) {
            CORNER[STEPS[s]]++;
            add(table, stride, FRACTION[STEPS[s]] - (s < 2 ? FRACTION[STEPS[s + 1]] : 0));
        }
        for (int group = 0; group < stride; group += 3) {
            for (int n = 0; n < 3; n++) {
                OUT[group + ORDER[n]] = SORTED[group + n];
            }
        }
    }

    private static void add(float[] table, int stride, double weight) {
        final int at = entry(CORNER[0], CORNER[1], CORNER[2]) * stride;
        for (int c = 0; c < stride; c++) {
            SORTED[c] += weight * table[at + c];
        }
    }

    // Stable sort of the three indices by key, largest first (Dart's compareTo(b, a); ties keep index order).
    private static void sortDesc(int[] idx, double[] key) {
        for (int i = 1; i < 3; i++) {
            final int cur = idx[i];
            int j = i - 1;
            while (j >= 0 && (key[idx[j]] < key[cur] || (key[idx[j]] == key[cur] && idx[j] > cur))) {
                idx[j + 1] = idx[j];
                j--;
            }
            idx[j + 1] = cur;
        }
    }
}
