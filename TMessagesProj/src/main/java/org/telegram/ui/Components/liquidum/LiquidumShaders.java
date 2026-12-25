/*
 * Part of iGram's Liquidum port (NeoUI's glass engine, adapted from Liquidum 1.1.0, MIT License,
 * Copyright (c) 2026 Mohammed AL-Samarraie).
 */
package org.telegram.ui.Components.liquidum;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.R;

/**
 * The AGSL sources of the ported shaders, read once and kept: every glass compiles its RuntimeShader from the same
 * string, and no resource is read on a frame.
 */
public final class LiquidumShaders {

    private LiquidumShaders() {
    }

    private static String glass, glassArrow, lens, scrollEdge, vibrant;

    /** glass.frag for a lone box with continuous corners. */
    public static synchronized String glass() {
        if (glass == null) {
            glass = AndroidUtilities.readRes(R.raw.liquidum_glass_material) + "\n"
                + AndroidUtilities.readRes(R.raw.liquid_glass_shader) + "\n"
                + AndroidUtilities.readRes(R.raw.liquidum_glass_main);
        }
        return glass;
    }

    /** glass.frag for a popover's glass with an arrow. */
    public static synchronized String glassArrow() {
        if (glassArrow == null) {
            glassArrow = AndroidUtilities.readRes(R.raw.liquidum_glass_material) + "\n"
                + AndroidUtilities.readRes(R.raw.liquid_glass_arrow_shader) + "\n"
                + AndroidUtilities.readRes(R.raw.liquidum_glass_main);
        }
        return glassArrow;
    }

    /** lens.frag: the liquid lens on its own (tab bar selection, switch and slider thumbs, segmented selection). */
    public static synchronized String lens() {
        if (lens == null) {
            lens = AndroidUtilities.readRes(R.raw.liquidum_glass_material) + "\n"
                + AndroidUtilities.readRes(R.raw.liquidum_lens);
        }
        return lens;
    }

    /** scroll_edge.frag: UIKit's soft scroll edge under a bar. */
    public static synchronized String scrollEdge() {
        if (scrollEdge == null) {
            scrollEdge = AndroidUtilities.readRes(R.raw.liquidum_scroll_edge);
        }
        return scrollEdge;
    }

    /** vibrant.frag: UIKit's vibrant label matrix over liquid glass. */
    public static synchronized String vibrant() {
        if (vibrant == null) {
            vibrant = AndroidUtilities.readRes(R.raw.liquidum_vibrant);
        }
        return vibrant;
    }
}
