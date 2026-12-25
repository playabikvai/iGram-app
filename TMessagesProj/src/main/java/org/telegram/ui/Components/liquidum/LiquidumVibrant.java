/*
 * Part of iGram's Liquidum port: NeoUI's vibrant.frag and adaptive contrast rules (tab_bar/appearance.dart),
 * adapted from Liquidum 1.1.0 (MIT License, Copyright (c) 2026 Mohammed AL-Samarraie).
 */
package org.telegram.ui.Components.liquidum;

import android.graphics.Color;
import android.graphics.RenderEffect;
import android.graphics.RuntimeShader;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.annotation.RequiresApi;

/**
 * Adaptive contrast and vibrant-label helper mirroring {@code res/raw/liquidum_vibrant.agsl} and NeoUI's
 * {@code GlassAppearance} luma hysteresis thresholds so labels on liquid glass stay legible in both light-on-dark
 * and dark-on-light conditions without washing out.
 */
public final class LiquidumVibrant {

    /** UIKit's vibrant label matrix constants (iOS 26.5, vibrant.frag). */
    public static final float VIBRANT_GAIN = 1.5f;
    public static final float VIBRANT_LUMA = 1.4f;
    public static final float VIBRANT_SCALE = 0.69f;
    public static final float VIBRANT_OFFSET = 0.9f;

    /** Adaptive appearance luma hysteresis thresholds (appearance.dart). */
    public static final float TO_DARK = 0.210f;
    public static final float TO_LIGHT = 0.492f;
    public static final float TO_DARK_IN_DARK_MODE = 0.584f;
    public static final float TO_LIGHT_IN_DARK_MODE = 0.867f;

    private LiquidumVibrant() {
    }

    /** Relative luminance (Rec. 709) in [0, 1]. */
    public static float luma(@ColorInt int color) {
        final float r = Color.red(color) / 255f;
        final float g = Color.green(color) / 255f;
        final float b = Color.blue(color) / 255f;
        return 0.2126f * r + 0.7152f * g + 0.0722f * b;
    }

    /**
     * Resolves whether glass over a backdrop of {@code backdropLuma} should use its dark appearance, with hysteresis
     * matching {@code appearance.dart}.
     */
    public static boolean isDarkAppearance(float backdropLuma, boolean systemDark, boolean previousDark) {
        final float toDark = systemDark ? TO_DARK_IN_DARK_MODE : TO_DARK;
        final float toLight = systemDark ? TO_LIGHT_IN_DARK_MODE : TO_LIGHT;
        if (previousDark && backdropLuma > toLight) {
            return false;
        }
        if (!previousDark && backdropLuma < toDark) {
            return true;
        }
        return previousDark;
    }

    /**
     * Picks a high-contrast foreground label color for glass surfaces given the estimated backdrop luminance and
     * system theme, preventing washed-out dark-on-white or light-on-dark labels.
     */
    @ColorInt
    public static int resolveLabelColor(float backdropLuma, boolean systemDark, boolean increaseContrast) {
        final boolean darkGlass = isDarkAppearance(backdropLuma, systemDark, systemDark);
        if (darkGlass) {
            return increaseContrast ? 0xFFFFFFFF : 0xF2FFFFFF;
        }
        return increaseContrast ? 0xFF000000 : 0xE6000000;
    }

    /**
     * CPU equivalent of {@code liquidum_vibrant.agsl} for API &lt; 33 or software-drawn glass labels.
     */
    @ColorInt
    public static int vibrantColor(@ColorInt int backdropColor, @ColorInt int labelColor, float strength) {
        final float s = Math.max(0f, Math.min(1f, strength));
        if (s <= 0f) {
            return backdropColor;
        }
        final float br = Color.red(backdropColor) / 255f;
        final float bg = Color.green(backdropColor) / 255f;
        final float bb = Color.blue(backdropColor) / 255f;
        final float l = 0.2126f * br + 0.7152f * bg + 0.0722f * bb;

        final float lr = Color.red(labelColor) / 255f * VIBRANT_OFFSET;
        final float lg = Color.green(labelColor) / 255f * VIBRANT_OFFSET;
        final float lb = Color.blue(labelColor) / 255f * VIBRANT_OFFSET;

        final float vr = clamp01(VIBRANT_SCALE * (VIBRANT_GAIN * br - VIBRANT_LUMA * l) + lr);
        final float vg = clamp01(VIBRANT_SCALE * (VIBRANT_GAIN * bg - VIBRANT_LUMA * l) + lg);
        final float vb = clamp01(VIBRANT_SCALE * (VIBRANT_GAIN * bb - VIBRANT_LUMA * l) + lb);

        final int r = Math.round((br + (vr - br) * s) * 255f);
        final int g = Math.round((bg + (vg - bg) * s) * 255f);
        final int b = Math.round((bb + (vb - bb) * s) * 255f);
        return Color.argb(Color.alpha(backdropColor), r, g, b);
    }

    /**
     * Creates a configured {@link RuntimeShader} for {@code liquidum_vibrant.agsl} on API 33+.
     */
    @RequiresApi(api = 33)
    @NonNull
    public static RuntimeShader createShader(float left, float top, float width, float height, @ColorInt int labelColor, float strength) {
        final RuntimeShader shader = new RuntimeShader(LiquidumShaders.vibrant());
        updateShader(shader, left, top, width, height, labelColor, strength);
        return shader;
    }

    /** Updates uniforms on an existing vibrant {@link RuntimeShader}. */
    @RequiresApi(api = 33)
    public static void updateShader(@NonNull RuntimeShader shader, float left, float top, float width, float height, @ColorInt int labelColor, float strength) {
        shader.setFloatUniform("uRect", left, top, Math.max(0f, width), Math.max(0f, height));
        shader.setFloatUniform("uMatrix", VIBRANT_GAIN, VIBRANT_LUMA, VIBRANT_SCALE, Math.max(0f, Math.min(1f, strength)));
        shader.setFloatUniform("uColor",
                Color.red(labelColor) / 255f * VIBRANT_OFFSET,
                Color.green(labelColor) / 255f * VIBRANT_OFFSET,
                Color.blue(labelColor) / 255f * VIBRANT_OFFSET,
                Color.alpha(labelColor) / 255f);
    }

    /** Wraps the vibrant shader as a {@link RenderEffect} consuming {@code img} as the backdrop input. */
    @RequiresApi(api = 33)
    @NonNull
    public static RenderEffect createEffect(@NonNull RuntimeShader shader) {
        return RenderEffect.createRuntimeShaderEffect(shader, "img");
    }

    private static float clamp01(float v) {
        return v < 0f ? 0f : (v > 1f ? 1f : v);
    }
}
