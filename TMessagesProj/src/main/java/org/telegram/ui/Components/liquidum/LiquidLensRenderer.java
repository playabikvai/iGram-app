/*
 * Part of iGram's Liquidum port: NeoUI's glass engine (adapted from Liquidum 1.1.0, MIT License,
 * Copyright (c) 2026 Mohammed AL-Samarraie), ported from engine/lens/lens.dart (LiquidLens, LensOptics, the lens's
 * uniforms) with lens.frag in res/raw/liquidum_lens.agsl.
 */
package org.telegram.ui.Components.liquidum;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.RectF;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.RuntimeShader;
import android.graphics.drawable.Drawable;

import androidx.annotation.RequiresApi;

import org.telegram.messenger.AndroidUtilities;

/**
 * UIKit's liquid lens on its own (lens.frag) over content recorded into a render node: the tab bar's selection, a
 * switch's or slider's thumb, a segmented control's selection. The owner records what the lens floats over into
 * {@link #beginContent}/{@link #endContent}, then calls {@link #draw} with the lens's rect (pixels), its lift and
 * flex. Everything is allocated once; a frame only sets uniforms and makes the RenderEffect Android requires for them.
 */
@RequiresApi(api = 33)
public final class LiquidLensRenderer {

    /** LensOptics: the large lens (the tab bar's) and the small one (switch and slider thumbs). */
    public static final int LARGE = 0;
    public static final int SMALL = 1;

    /** The bar's lens's shadow strength (lens_material.glsl). */
    public static final float BAR_SHADOW = 0.1086f;

    // the appearance's lens rim and resting pill matrices (appearance.dart)
    private static final float[] LENS_RIM_LIGHT = {1.5f, 0.4374f, 1.125f};
    private static final float[] LENS_RIM_DARK = {1.5f, 0.5f, 0.75f};
    private static final float[] PILL_LIGHT = {1.2f, 1.1294f, -0.2f};
    private static final float[] PILL_DARK = {1.116f, 0.958f, 0.135f};
    // all stages: warp, inner, dispersion, platter, rest, content, rim, shadow, press
    private static final float STAGES = 511f;

    private final RenderNode content = new RenderNode("LiquidumLensContent");
    private final RenderNode lensNode = new RenderNode("LiquidumLens");
    private final RuntimeShader shader = new RuntimeShader(LiquidumShaders.lens());

    // LensOptics
    private float inner, innerHeight, blur, blurDepth, shadow, faceBlack, saturation, topShade, rim, rimShade, warp, dispersion;
    private int shadowColor = Color.BLACK;
    // the resting pill's tint, painted (a switch's white thumb): none for the tab bar's
    private int restPaint;
    private int width, height;
    // the tab bar's tabs (backdrop.frag's content growth and edge pull): centres x, count, centre y
    private final float[] tabCenters = new float[6];
    private int tabCount;
    private float tabCenterY;

    public LiquidLensRenderer(int variant, float liftedHeightPt) {
        setOptics(variant, liftedHeightPt, 9);
    }

    /** LensOptics.large(h) (inner a quarter of the height, a tenth deep) or LensOptics.small(h, warp). */
    public void setOptics(int variant, float liftedHeightPt, float smallWarp) {
        if (variant == SMALL) {
            inner = liftedHeightPt / 2;
            innerHeight = 0.18f * liftedHeightPt;
            blur = 1.25f;
            blurDepth = 10;
            shadow = BAR_SHADOW * 1.8f;
            faceBlack = 0.1f;
            saturation = 1.11f;
            topShade = 0;
            rim = 0.43f;
            rimShade = 0.49f;
            warp = smallWarp;
            dispersion = liftedHeightPt / 70f;
        } else {
            inner = liftedHeightPt / 4;
            innerHeight = liftedHeightPt / 10;
            blur = 0;
            blurDepth = 0;
            shadow = BAR_SHADOW;
            faceBlack = 0;
            saturation = 1;
            topShade = 1;
            rim = 1;
            rimShade = 0;
            warp = 9;
            dispersion = 1;
        }
    }

    /** The tab bar's lens exactly (LensOptics.bar: lens_material.glsl's inputs). */
    public void setBarOptics() {
        setOptics(LARGE, 70, 9);
        inner = 17.5f;
        innerHeight = 7;
    }

    /** The shadow's fill: black for the large lens, a gray from the control's tint for the small one. */
    public void setShadowColor(int color) {
        shadowColor = color;
    }

    /** The resting pill painted with a color as it is (GlassTint.paint): the switch's and slider's white thumb. */
    public void setRestPaint(int color) {
        restPaint = color;
    }

    /**
     * The tab bar's tabs, for backdrop.frag's lifted content: each tab's centre x (pixels of the owner, up to 6), their
     * centre y. Count 0 (the default): not a tab bar, nothing grows.
     */
    public void setTabs(float[] centersX, int count, float centerY) {
        tabCount = Math.min(Math.max(count, 0), tabCenters.length);
        for (int i = 0; i < tabCenters.length; i++) {
            tabCenters[i] = i < tabCount ? centersX[i] : 0f;
        }
        tabCenterY = centerY;
    }

    /** Starts recording what the lens floats over, a width × height area of the owner. */
    public Canvas beginContent(int width, int height) {
        this.width = width;
        this.height = height;
        content.setPosition(0, 0, width, height);
        lensNode.setPosition(0, 0, width, height);
        return content.beginRecording();
    }

    public void endContent() {
        content.endRecording();
    }

    /** Draws the recorded content as it is. */
    public void drawContent(Canvas canvas) {
        canvas.drawRenderNode(content);
    }

    /**
     * Draws the lens over the content: {@code lens} its rect in the owner's pixels as drawn (grown and flexed),
     * {@code lift} 0 to 1, {@code lensScale} sqrt of the flex's x·y scale, {@code underlay} the color under transparent
     * content (the platter's, opaque), {@code opacity} how much of it shows. {@code backdrop}, when given, is drawn
     * under the content for the lens to read (the platter: the owner's background, already drawn on the canvas).
     */
    public void draw(Canvas canvas, Drawable backdrop, RectF lens, float lift, float lensScale, boolean dark, int underlay, float opacity) {
        if (width <= 0 || height <= 0 || !canvas.isHardwareAccelerated()) {
            return;
        }
        final float px = AndroidUtilities.density;
        final float[] lr = dark ? LENS_RIM_DARK : LENS_RIM_LIGHT;
        final float[] pill = dark ? PILL_DARK : PILL_LIGHT;
        shader.setFloatUniform("uPass", 1f, 0f, px, 0f);
        shader.setFloatUniform("uLens", lens.centerX(), lens.centerY(), lens.width() / 2f, lens.height() / 2f);
        shader.setFloatUniform("uOptics", lift, lensScale, 1f, STAGES);
        shader.setFloatUniform("uLensRim", lr[0], lr[1], lr[2], 0f);
        shader.setFloatUniform("uPill", pill[0], pill[1], pill[2], 0f);
        shader.setFloatUniform("uShow", Math.max(0f, Math.min(1f, opacity)), 0f, 0f, 0f);
        shader.setFloatUniform("uInner", inner, innerHeight, blur, shadow);
        shader.setFloatUniform("uFace", faceBlack, rim, warp, 0f);
        shader.setFloatUniform("uMore", saturation, topShade, blurDepth, dispersion);
        shader.setFloatUniform("uShade", Color.red(shadowColor) / 255f, Color.green(shadowColor) / 255f, Color.blue(shadowColor) / 255f, 0f);
        // UIKit's small lens's dark highlight matrix (its glass filter's, light; the lift in dark fitted)
        shader.setFloatUniform("uRimShade", 3.436f, 0.859f, dark ? -0.034f : -1.2906f, rimShade);
        if (Color.alpha(restPaint) > 0) {
            final float r = Color.red(restPaint) / 255f, g = Color.green(restPaint) / 255f, b = Color.blue(restPaint) / 255f;
            shader.setFloatUniform("uRestBright", r, g, b, Color.alpha(restPaint) / 255f);
            shader.setFloatUniform("uRestDark", r, g, b, 1f);
        } else {
            shader.setFloatUniform("uRestBright", 0f, 0f, 0f, 0f);
            shader.setFloatUniform("uRestDark", 0f, 0f, 0f, 0f);
        }
        shader.setFloatUniform("uLensBright", 0f, 0f, 0f, 0f);
        shader.setFloatUniform("uLensDark", 0f, 0f, 0f, 0f);
        shader.setFloatUniform("uTabsA", tabCenters[0], tabCenters[1], tabCenters[2], tabCenters[3]);
        shader.setFloatUniform("uTabsB", tabCenters[4], tabCenters[5], tabCount, tabCenterY);
        shader.setFloatUniform("underlay", Color.red(underlay) / 255f, Color.green(underlay) / 255f, Color.blue(underlay) / 255f, 1f);
        lensNode.setRenderEffect(RenderEffect.createRuntimeShaderEffect(shader, "img"));
        final Canvas c = lensNode.beginRecording();
        if (backdrop != null) {
            backdrop.draw(c);
        }
        c.drawRenderNode(content);
        lensNode.endRecording();
        canvas.drawRenderNode(lensNode);
    }

    public void discard() {
        content.discardDisplayList();
        lensNode.discardDisplayList();
    }
}
