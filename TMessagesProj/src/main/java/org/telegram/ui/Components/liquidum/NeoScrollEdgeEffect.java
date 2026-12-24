/*
 * Part of iGram's Liquidum port: NeoUI's ScrollEdgeEffect (engine/bars/scroll_edge.dart, page.dart _EdgeLook) with
 * scroll_edge.frag in res/raw/liquidum_scroll_edge.agsl (adapted from Liquidum 1.1.0, MIT License,
 * Copyright (c) 2026 Mohammed AL-Samarraie).
 */
package org.telegram.ui.Components.liquidum;

import android.graphics.Color;
import android.graphics.RenderEffect;
import android.graphics.RuntimeShader;
import android.view.View;

import androidx.annotation.RequiresApi;

import org.telegram.messenger.AndroidUtilities;

/**
 * UIKit's soft scroll edge on a scrolling view under a bar (Android 13+): set on the view as its render effect, it
 * blurs (up to 1.72pt) and washes the content toward the page's background past the bar's edge line, through a soft
 * step of sigma 18pt. Looks by the content's luma, as UIKit's (wash 0.8 light, black 0.25 over darker content light;
 * dark: wash 0.85, 0.6, 0.3). The view keeps one shader; the effect is remade only when an input changes.
 */
@RequiresApi(api = 33)
public final class NeoScrollEdgeEffect {

    public static final float SIGMA = 18f;
    public static final float BLUR_SIGMA = 1.72f;

    private final RuntimeShader across = new RuntimeShader(LiquidumShaders.scrollEdge());
    private final RuntimeShader down = new RuntimeShader(LiquidumShaders.scrollEdge());
    private float edgeY = Float.NaN, blur, black, wash;
    private boolean barAbove;
    private int washColor;
    private RenderEffect effect;

    /** The look UIKit picks over content of this mean luma (sRGB): {black, wash} into out. */
    public static void look(float luma, boolean dark, float[] out) {
        if (dark) {
            out[0] = 0;
            out[1] = luma < 0.35f ? 0.85f : luma < 0.85f ? 0.6f : 0.3f;
        } else if (luma < 0.675f) {
            out[0] = 0.25f;
            out[1] = 0;
        } else {
            out[0] = 0;
            out[1] = 0.8f;
        }
    }

    /**
     * Sets the effect on view: the edge line at edgeY (the view's pixels), the bar above it or below, how much of the
     * blur, black and wash shows (already faded as the effect comes and goes), the page's background color.
     */
    public void apply(View view, float edgeY, boolean barAbove, float blur, float black, float wash, int washColor) {
        if (blur <= 0.001f && black <= 0.001f && wash <= 0.001f) {
            if (effect != null) {
                effect = null;
                view.setRenderEffect(null);
            }
            return;
        }
        if (effect != null && edgeY == this.edgeY && barAbove == this.barAbove && blur == this.blur
                && black == this.black && wash == this.wash && washColor == this.washColor) {
            return;
        }
        this.edgeY = edgeY;
        this.barAbove = barAbove;
        this.blur = blur;
        this.black = black;
        this.wash = wash;
        this.washColor = washColor;
        final float k = AndroidUtilities.density;
        final float r = Color.red(washColor) / 255f, g = Color.green(washColor) / 255f, b = Color.blue(washColor) / 255f;
        for (int i = 0; i < 2; i++) {
            final RuntimeShader s = i == 0 ? across : down;
            s.setFloatUniform("uEdge", edgeY, barAbove ? 1f : -1f, SIGMA * k, BLUR_SIGMA * k);
            s.setFloatUniform("uAmount", blur, black, wash, i == 0 ? 1f : 0f);
            s.setFloatUniform("uWash", r, g, b, 1f);
        }
        effect = RenderEffect.createChainEffect(
            RenderEffect.createRuntimeShaderEffect(down, "content"),
            RenderEffect.createRuntimeShaderEffect(across, "content"));
        view.setRenderEffect(effect);
    }

    public void clear(View view) {
        effect = null;
        edgeY = Float.NaN;
        view.setRenderEffect(null);
    }
}
