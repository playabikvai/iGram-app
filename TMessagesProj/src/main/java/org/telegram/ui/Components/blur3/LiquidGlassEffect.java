package org.telegram.ui.Components.blur3;

import android.graphics.Color;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.RuntimeShader;
import android.graphics.Shader;

import androidx.annotation.RequiresApi;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.liquidum.GlassOptics;
import org.telegram.ui.Components.liquidum.GlassTint;
import org.telegram.ui.Components.liquidum.LiquidumShaders;

import java.util.Arrays;

/**
 * iGram: the glass of NeoUI's engine (Liquidum port, glass.frag's glass pass in AGSL) on a render node whose content is
 * the frosted backdrop. UIKit's inputs come from the shape's size (GlassOptics) and the backdrop's luma (in the shader,
 * appearance.dart's face and rim); a chromatic background color of the drawable is the glass's tint
 * (UIGlassEffect.tintColor), a neutral one is replaced by the glass's own face, as NeoUI has no such fill.
 * Shaders are compiled from cached sources; uniforms are set only when an input changes.
 */
@RequiresApi(api = 33)
public class LiquidGlassEffect {

    private final RenderNode node;
    // the arrow costs the shader a lot: a shape without it keeps the plain one
    private final RuntimeShader plainShader;
    private RuntimeShader arrowShader;
    private RuntimeShader shader;
    private RenderEffect effect;

    /** The effects by the phase of the node on the grid of the downsample, they keep the uniforms they were made with. */
    private RenderEffect[] effectPool;
    private float[] effectPoolCenterX;
    private float[] effectPoolCenterY;

    private final GlassOptics optics = new GlassOptics();
    private final GlassTint tintLight = new GlassTint();
    private final GlassTint tintDark = new GlassTint();

    public LiquidGlassEffect(RenderNode node) {
        this.node = node;
        shader = plainShader = new RuntimeShader(LiquidumShaders.glass());
        node.setRenderEffect(effect = RenderEffect.createRuntimeShaderEffect(shader, "img"));
    }

    private int downsample;
    private float width, height;
    private float radiusLeftTop;
    private float radiusRightTop;
    private float radiusRightBottom;
    private float radiusLeftBottom;
    private float thickness;
    private int foregroundColor;
    private boolean dark;
    private boolean initialized;

    private float arrowHeight, arrowTipRadius, arrowFilletRadius, arrowStripe;
    private float arrowAxisX, arrowAxisY, arrowDirX, arrowDirY;
    private boolean arrowChanged;

    // the press (GlassPress), in the pixels of the screen from the body's origin
    private float pressWash, glowX, glowY, glowInv, glowAlpha;
    private boolean pressChanged;

    // optional live backdrop blur chained before the glass shader (0: input is already blurred)
    private float backdropBlurPx;
    private boolean blurChanged;

    /** Chains a hardware Gaussian blur before the glass shader when the node records a live backdrop. */
    public void setBackdropBlurRadius(float radiusPx) {
        final float clamped = Math.max(0f, radiusPx);
        if (Math.abs(backdropBlurPx - clamped) > 0.25f) {
            backdropBlurPx = clamped;
            blurChanged = true;
        }
    }

    private RenderEffect buildEffect() {
        final RenderEffect shaderEffect = RenderEffect.createRuntimeShaderEffect(shader, "img");
        if (backdropBlurPx > 0.5f) {
            final RenderEffect blurEffect = RenderEffect.createBlurEffect(backdropBlurPx, backdropBlurPx, Shader.TileMode.CLAMP);
            return RenderEffect.createChainEffect(shaderEffect, blurEffect);
        }
        return shaderEffect;
    }

    /**
     * An arrow on a side of the shape (a hint), see {@link org.telegram.ui.Components.blur3.drawable.BlurredBackgroundDrawable#setArrow}.
     * In the pixels of the screen: the point of the edge on the arrow's axis from the shape's center, the direction out of
     * it, the half width of the stripe of the edge the arrow changes.
     */
    public void setArrow(float axisX, float axisY, float dirX, float dirY, float height, float tipRadius, float filletRadius, float stripe) {
        if (arrowAxisX != axisX || arrowAxisY != axisY || arrowDirX != dirX || arrowDirY != dirY
                || arrowHeight != height || arrowTipRadius != tipRadius || arrowFilletRadius != filletRadius || arrowStripe != stripe) {
            arrowAxisX = axisX;
            arrowAxisY = axisY;
            arrowDirX = dirX;
            arrowDirY = dirY;
            arrowHeight = height;
            arrowTipRadius = tipRadius;
            arrowFilletRadius = filletRadius;
            arrowStripe = stripe;
            arrowChanged = true;
        }
    }

    public void clearArrow() {
        setArrow(0, 0, 0, 0, 0, 0, 0, 0);
    }

    /**
     * The press on the glass (NeoUI's GlassPress): its wash, and its glow (center in the pixels of the screen from the
     * body's origin, 1 / (2 variance) in screen pixels, peak alpha). Zeros for none.
     */
    public void setPress(float wash, float glowCenterX, float glowCenterY, float glowInvTwoVariance, float glowPeak) {
        if (pressWash != wash || glowX != glowCenterX || glowY != glowCenterY || glowInv != glowInvTwoVariance || glowAlpha != glowPeak) {
            pressWash = wash;
            glowX = glowCenterX;
            glowY = glowCenterY;
            glowInv = glowInvTwoVariance;
            glowAlpha = glowPeak;
            pressChanged = true;
        }
    }

    /**
     * Sizes are of the shape on the screen, its rect {@code bodyX, bodyY} from the shape's origin (the arrow is out of it).
     * The node may be downsampled: {@code downsample} pixels of the screen in a pixel of it, its origin {@code nodeOffset}
     * away from the shape's. The shader works in the pixels of the node. {@code intensity} and {@code index} are no
     * longer used: UIKit's refraction follows the shape's size.
     */
    public void update(
        float width, float height,
        float bodyX, float bodyY,
        float radiusLeftTop, float radiusRightTop, float radiusRightBottom, float radiusLeftBottom,

        float thickness,
        float intensity,
        float index,
        int foregroundColor,

        float nodeOffsetX, float nodeOffsetY,
        int downsample
    ) {
        if (radiusLeftTop + radiusLeftBottom > height) {
            float a = radiusLeftTop / (radiusLeftTop + radiusLeftBottom);
            radiusLeftTop = height * a;
            radiusLeftBottom = height * (1.0f - a);
        }
        if (radiusRightTop + radiusRightBottom > height) {
            float a = radiusRightTop / (radiusRightTop + radiusRightBottom);
            radiusRightTop = height * a;
            radiusRightBottom = height * (1.0f - a);
        }
        final boolean isDark = Theme.isCurrentThemeDark();

        if (
            !initialized ||
            this.downsample != downsample ||
            Math.abs(this.width - width) > 0.1f ||
            Math.abs(this.height - height) > 0.1f ||
            Math.abs(this.radiusLeftTop - radiusLeftTop) > 0.1f ||
            Math.abs(this.radiusRightTop - radiusRightTop) > 0.1f ||
            Math.abs(this.radiusRightBottom - radiusRightBottom) > 0.1f ||
            Math.abs(this.radiusLeftBottom - radiusLeftBottom) > 0.1f ||
            Math.abs(this.thickness - thickness) > 0.1f ||
            this.foregroundColor != foregroundColor ||
            this.dark != isDark ||
            arrowChanged ||
            pressChanged ||
            blurChanged
        ) {
            initialized = true;
            arrowChanged = false;
            pressChanged = false;
            blurChanged = false;
            if (arrowHeight > 0) {
                if (arrowShader == null) {
                    arrowShader = new RuntimeShader(LiquidumShaders.glassArrow());
                }
                shader = arrowShader;
            } else {
                shader = plainShader;
            }
            this.foregroundColor = foregroundColor;
            this.dark = isDark;

            final float scale = 1f / downsample;
            final float density = Math.max(AndroidUtilities.density, 0.1f);
            // the short side, in points: UIKit's inputs follow it (a lone glass is its own smallest and largest)
            final float shortSide = Math.min(width, height) / density;
            optics.set(shortSide, shortSide, GlassOptics.STYLE_REGULAR);

            this.downsample = downsample;
            this.width = width;
            this.height = height;
            this.radiusRightBottom = radiusRightBottom;
            this.radiusRightTop = radiusRightTop;
            this.radiusLeftBottom = radiusLeftBottom;
            this.radiusLeftTop = radiusLeftTop;
            this.thickness = thickness;

            shader.setFloatUniform("size", width / 2 * scale, height / 2 * scale);
            shader.setFloatUniform("radius", radiusRightBottom * scale, radiusRightTop * scale, radiusLeftBottom * scale, radiusLeftTop * scale);
            // pixels per point, ovalization (0.5 for regular glass over 64pt), system dark, large glass's fixed face
            shader.setFloatUniform("gpass", density * scale, shortSide > 64 ? 0.5f : 0f, isDark ? 1f : 0f, shortSide > 64 ? 1f : 0f);
            shader.setFloatUniform("goptics", (float) optics.inner, (float) optics.innerHeight, 1f, 1f);
            shader.setFloatUniform("gmore", pressWash, (float) GlassOptics.bleedOpacity(shortSide, isDark), 0f, 0f);
            shader.setFloatUniform("gglow", glowX * scale, glowY * scale, glowInv * downsample * downsample, glowAlpha);
            setTint(foregroundColor);
            if (shader == arrowShader) {
                shader.setFloatUniform("thickness", thickness * scale);
                shader.setFloatUniform("arrow", arrowHeight * scale, arrowTipRadius * scale, arrowFilletRadius * scale, arrowStripe * scale);
                shader.setFloatUniform("arrow_axis", arrowAxisX * scale, arrowAxisY * scale, arrowDirX, arrowDirY);
            }

            // and the last one for a node off the grid of the screen, e.g. a view on its way
            final int poolSize = downsample * downsample + 1;
            if (effectPool == null || effectPool.length != poolSize) {
                effectPool = new RenderEffect[poolSize];
                effectPoolCenterX = new float[poolSize];
                effectPoolCenterY = new float[poolSize];
            } else {
                Arrays.fill(effectPool, null);
            }
        }

        final float centerX = (bodyX + width / 2 - nodeOffsetX) / downsample;
        final float centerY = (bodyY + height / 2 - nodeOffsetY) / downsample;
        final boolean onGrid = nodeOffsetX == (int) nodeOffsetX && nodeOffsetY == (int) nodeOffsetY;
        final int effectIndex = onGrid
            ? Math.floorMod((int) -nodeOffsetY, downsample) * downsample + Math.floorMod((int) -nodeOffsetX, downsample)
            : effectPool.length - 1;
        RenderEffect phaseEffect = effectPool[effectIndex];
        if (phaseEffect == null || effectPoolCenterX[effectIndex] != centerX || effectPoolCenterY[effectIndex] != centerY) {
            shader.setFloatUniform("center", centerX, centerY);
            if (glowAlpha > 0) {
                // the glow is about the body's origin: placed with the center
                final float originX = (bodyX - nodeOffsetX) / downsample;
                final float originY = (bodyY - nodeOffsetY) / downsample;
                shader.setFloatUniform("gglow", originX + glowX / downsample, originY + glowY / downsample, glowInv * downsample * downsample, glowAlpha);
            }
            phaseEffect = buildEffect();
            effectPool[effectIndex] = phaseEffect;
            effectPoolCenterX[effectIndex] = centerX;
            effectPoolCenterY[effectIndex] = centerY;
        }
        if (effect != phaseEffect) {
            node.setRenderEffect(effect = phaseEffect);
        }
    }

    /**
     * The drawable's color as UIKit's tint: a chromatic one (an accent-colored button, a colored badge) tints the glass;
     * a neutral one (Telegram's themed glass fill) is left to the glass's own face, as NeoUI's glass has no such fill.
     */
    private void setTint(int color) {
        final int a = Color.alpha(color);
        boolean chromatic = false;
        if (a >= 60) {
            final int r = Color.red(color), g = Color.green(color), b = Color.blue(color);
            final int max = Math.max(r, Math.max(g, b)), min = Math.min(r, Math.min(g, b));
            chromatic = max > 0 && (max - min) / (float) max > 0.35f && max > 60;
        }
        if (chromatic) {
            tintLight.set(color, false);
            tintDark.set(color, true);
        } else {
            tintLight.setNone();
            tintDark.setNone();
        }
        shader.setFloatUniform("tintLightBright", tintLight.bright[0], tintLight.bright[1], tintLight.bright[2], tintLight.alpha);
        shader.setFloatUniform("tintLightDark", tintLight.dark[0], tintLight.dark[1], tintLight.dark[2], 0f);
        shader.setFloatUniform("tintDarkBright", tintDark.bright[0], tintDark.bright[1], tintDark.bright[2], tintDark.alpha);
        shader.setFloatUniform("tintDarkDark", tintDark.dark[0], tintDark.dark[1], tintDark.dark[2], 0f);
    }
}
