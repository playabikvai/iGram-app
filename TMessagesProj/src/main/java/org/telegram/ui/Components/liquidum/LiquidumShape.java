/*
 * Part of iGram's Liquidum port: shared continuous-corner geometry, thickness, and rim lighting helper ported from
 * NeoUI's glass.frag / glass_material.glsl (adapted from Liquidum 1.1.0, MIT License,
 * Copyright (c) 2026 Mohammed AL-Samarraie).
 */
package org.telegram.ui.Components.liquidum;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.os.Build;

import androidx.annotation.NonNull;

import org.telegram.messenger.AndroidUtilities;

/**
 * Shared continuous-corner shape, optical thickness, and rim-lighting helper for circles, capsules, and rounded
 * glass panels. Matches the constants and math in {@code res/raw/liquidum_glass_material.agsl} and
 * {@code glass.frag} so API &lt; 33 fallbacks, outlines, and press-scale bounds stay consistent with the AGSL shaders.
 */
public final class LiquidumShape {

    /** The rim band depth inside the edge (points). */
    public static final float RIM_HEIGHT_PT = 1.0f;
    /** The rim curvature falloff across the 1pt band. */
    public static final float RIM_CURVATURE = 0.7f;
    /** Default lens thickness in dp for glass shapes. */
    public static final int DEFAULT_THICKNESS_DP = 11;
    /** Outward gradient corner rounding factor from glass.frag (5/3). */
    public static final float GRADIENT_ROUND = 5f / 3f;
    /** Frost inset from the glass edge in pixels. */
    public static final float FROST_INSET_PX = 2.0f;
    /** Normalized key/fill light direction (45 deg up-left). */
    public static final float LIGHT_XY = 0.70710678f;

    private static final float[] TMP_RADII = new float[8];

    private LiquidumShape() {
    }

    /**
     * Clamps corner radii so adjacent corners never exceed the shape's width or height, preventing visual folding
     * or square clipping on capsules and circles.
     */
    public static float clampRadius(float widthPx, float heightPx, float radiusPx) {
        if (radiusPx <= 0f || widthPx <= 0f || heightPx <= 0f) {
            return 0f;
        }
        return Math.min(radiusPx, Math.min(widthPx, heightPx) * 0.5f);
    }

    /**
     * Computes the lens thickness in pixels for a glass shape of the given size, matching
     * {@code BlurredBackgroundDrawable} and {@code LiquidumSurface}.
     */
    public static int thicknessPx(float widthPx, float heightPx, int requestedThicknessPx) {
        final int base = requestedThicknessPx <= 0 ? AndroidUtilities.dp(DEFAULT_THICKNESS_DP) : requestedThicknessPx;
        final int limit = Math.max(1, (int) (Math.min(Math.max(0f, widthPx), Math.max(0f, heightPx)) / 5f));
        return Math.max(1, Math.min(base, limit));
    }

    /**
     * Builds a capsule or rounded-rect path with clamped radii (safe for outlines, clipping, and fallback fills).
     */
    public static void buildCapsulePath(@NonNull Path out, @NonNull RectF rect, float topRadius, float bottomRadius) {
        out.rewind();
        if (rect.isEmpty()) {
            return;
        }
        final float maxR = Math.min(rect.width(), rect.height()) * 0.5f;
        float t = Math.max(0f, Math.min(topRadius, maxR));
        float b = Math.max(0f, Math.min(bottomRadius, maxR));
        if (t + b > rect.height()) {
            final float k = rect.height() / (t + b);
            t *= k;
            b *= k;
        }
        TMP_RADII[0] = TMP_RADII[1] = TMP_RADII[2] = TMP_RADII[3] = t;
        TMP_RADII[4] = TMP_RADII[5] = TMP_RADII[6] = TMP_RADII[7] = b;
        out.addRoundRect(rect, TMP_RADII, Path.Direction.CW);
        out.close();
    }

    /**
     * Applies a safe rounded/capsule {@link Outline} in local coordinates {@code (0, 0, width, height)} for
     * {@link android.graphics.RenderNode#setOutline(Outline)} or {@link android.view.ViewOutlineProvider}.
     */
    public static void applyOutline(@NonNull Outline outline, int width, int height, float topRadius, float bottomRadius, @NonNull Path localPath) {
        if (width <= 0 || height <= 0) {
            outline.setEmpty();
            return;
        }
        final float maxR = Math.min(width, height) * 0.5f;
        final float t = Math.max(0f, Math.min(topRadius, maxR));
        final float b = Math.max(0f, Math.min(bottomRadius, maxR));
        if (Math.abs(t - b) < 0.5f) {
            outline.setRoundRect(0, 0, width, height, t);
        } else {
            final RectF local = new RectF(0f, 0f, width, height);
            buildCapsulePath(localPath, local, t, b);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                outline.setPath(localPath);
            } else {
                outline.setConvexPath(localPath);
            }
        }
        outline.setAlpha(1f);
    }

    /**
     * Apple continuous-corner inset matching {@code continuousInset()} in {@code liquidum_glass_material.agsl}.
     * Used by software or diagnostic tooling needing the exact signed-distance offset from a circular corner.
     */
    public static float continuousInset(float px, float py, float cx, float cy, float halfW, float halfH, float r) {
        if (r <= 0f) {
            return 0f;
        }
        final float vx = Math.abs(px - cx) - (halfW - r);
        final float vy = Math.abs(py - cy) - (halfH - r);
        final float denom = 1.057f * r;
        final float roomX = Math.max(0f, Math.min(1f, 2f * (halfW - r) / denom));
        final float roomY = Math.max(0f, Math.min(1f, 2f * (halfH - r) / denom));
        float inset = 0f;
        if (vy > 0f) {
            if (vx < 0f) {
                final float u = Math.min(-vx / r / 0.52f, 1f);
                inset += roomX * 0.0128f * (1f - u) * (1f - u);
            } else {
                final float phi = (float) Math.atan2(vx, vy);
                final float w = Math.max(1f - phi / 0.55f, 0f);
                inset += roomX * 0.0128f * w * w * (1f + 10.3f * phi);
            }
        }
        if (vx > 0f) {
            if (vy < 0f) {
                final float u = Math.min(-vy / r / 0.52f, 1f);
                inset += roomY * 0.0128f * (1f - u) * (1f - u);
            } else {
                final float phi = (float) Math.atan2(vy, vx);
                final float w = Math.max(1f - phi / 0.55f, 0f);
                inset += roomY * 0.0128f * w * w * (1f + 10.3f * phi);
            }
        }
        return inset * r;
    }

    /**
     * Draws a crisp 1pt specular glass rim stroke for API &lt; 33 or non-shader fallback panels/capsules.
     */
    public static void drawRimFallback(@NonNull Canvas canvas, @NonNull Path shapePath, @NonNull Paint paint, boolean dark, float alpha) {
        if (alpha <= 0f) {
            return;
        }
        final float strokePx = Math.max(1f, AndroidUtilities.density * RIM_HEIGHT_PT);
        final int baseAlpha = Math.round((dark ? 48 : 115) * Math.min(1f, alpha));
        if (baseAlpha <= 0) {
            return;
        }
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(strokePx);
        paint.setColor(Color.argb(baseAlpha, 255, 255, 255));
        canvas.save();
        canvas.clipPath(shapePath);
        canvas.drawPath(shapePath, paint);
        canvas.restore();
        paint.setStyle(Paint.Style.FILL);
    }
}
