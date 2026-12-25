/*
 * Part of iGram's Liquidum port (NeoUI's glass engine, adapted from Liquidum 1.1.0, MIT License,
 * Copyright (c) 2026 Mohammed AL-Samarraie): the large glass of NeoUI's GlassAlert, GlassSheet and NeoToast on the
 * windows Android shows them in.
 */
package org.telegram.ui.Components.liquidum;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Matrix;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LiteMode;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.Utilities;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.blur3.LiquidGlassEffect;

import java.lang.ref.WeakReference;

/**
 * A panel of NeoUI's glass (glass.frag through {@link LiquidGlassEffect}) over a live backdrop pass when a host view
 * is attached ({@link #setBackdropView}), or over a blurred snapshot of the screen taken when a separate window is shown
 * ({@link #capture}).
 * <p>
 * Android 13+ with the liquid glass on: records the live backdrop (or snapshot) into a {@link RenderNode} and applies
 * {@link LiquidGlassEffect} with a chained hardware Gaussian blur for live backdrops.
 * Android 12 (API 31–32) or liquid glass off with a live backdrop: uses a live frosted {@link RenderEffect} blur
 * fallback under the panel's fallback tint and {@link LiquidumShape#drawRimFallback}.
 * Below API 31 or without a live backdrop: uses the frosted snapshot under the panel's color, or the color alone.
 */
public final class LiquidumSurface extends Drawable {

    /** The snapshot's scale down: as Telegram's dialogs take theirs. */
    public static final float SNAPSHOT_DOWNSCALE = 8f;
    /** Hardware blur radius (dp) used for the live backdrop pass. */
    private static final float LIVE_BLUR_DP = 14f;

    private final Rect shape = new Rect();
    private final RectF shapeF = new RectF();
    private final Path path = new Path();
    private final Path localPath = new Path();
    private final float[] radii = new float[8];
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bitmapPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int[] backdropLoc = new int[2];

    private float radiusTop, radiusBottom;
    private int fallbackColor = 0xFFFFFFFF;
    private int dimColor;
    private int tintColor;
    private boolean shadow = true;
    private int alpha = 255;

    @Nullable private WeakReference<View> backdropViewRef;
    private boolean drawingLiveBackdrop;

    @Nullable private Bitmap snapshot;
    @Nullable private Matrix snapshotMatrix;
    private int sourceX, sourceY;

    // Android 13+: the backdrop in a node with the glass effect, in a node clipped to the shape
    private Object fillNode, shapeNode, effect, outline;
    // Android 12+: cached frosted blur RenderEffect for non-shader live backdrop fallback
    private Object liveBlurEffect;
    private float liveBlurRadiusPx = -1f;
    private boolean recordInvalid = true;
    private boolean recordedDark;

    public LiquidumSurface() {
        fillPaint.setStyle(Paint.Style.FILL);
        shadowPaint.setStyle(Paint.Style.FILL);
        shadowPaint.setColor(0);
        rimPaint.setStyle(Paint.Style.STROKE);
    }

    /** Whether the liquid glass draws (Android 13+, the setting on, not a low-end device). */
    public static boolean isLiquid() {
        return Build.VERSION.SDK_INT >= 33
                && LiteMode.isEnabled(LiteMode.FLAG_LIQUID_GLASS)
                && SharedConfig.getDevicePerformanceClass() != SharedConfig.PERFORMANCE_CLASS_LOW;
    }

    /**
     * Takes the blurred snapshot of the whole screen (every window of the app) once, scaled down; {@code done} gets
     * the bitmap and the matrix that maps it onto the screen's pixels, or nulls.
     */
    public static void capture(@NonNull Utilities.Callback2<Bitmap, Matrix> done) {
        try {
            AndroidUtilities.makeGlobalBlurBitmap(bitmap -> {
                if (bitmap == null) {
                    done.run(null, null);
                    return;
                }
                final Matrix m = new Matrix();
                m.setScale(
                        (float) AndroidUtilities.displaySize.x / bitmap.getWidth(),
                        (float) (AndroidUtilities.displaySize.y + AndroidUtilities.statusBarHeight + AndroidUtilities.navigationBarHeight) / bitmap.getHeight());
                done.run(bitmap, m);
            }, SNAPSHOT_DOWNSCALE);
        } catch (Throwable e) {
            done.run(null, null);
        }
    }

    /**
     * Attaches a live view behind this surface so the glass blurs and refracts moving content in real time instead of
     * relying on a frozen window snapshot. Pass {@code null} to detach.
     */
    public void setBackdropView(@Nullable View view) {
        final View current = backdropViewRef != null ? backdropViewRef.get() : null;
        if (current != view) {
            backdropViewRef = view != null ? new WeakReference<>(view) : null;
            recordInvalid = true;
            invalidateSelf();
        }
    }

    @Nullable
    private View getLiveBackdropView() {
        if (backdropViewRef == null) {
            return null;
        }
        final View v = backdropViewRef.get();
        if (v == null || !v.isAttachedToWindow() || v.getWidth() <= 0 || v.getHeight() <= 0) {
            return null;
        }
        return v;
    }

    public boolean hasLiveBackdrop() {
        return getLiveBackdropView() != null;
    }

    public void setSnapshot(@Nullable Bitmap bitmap, @Nullable Matrix matrix) {
        snapshot = bitmap;
        snapshotMatrix = matrix;
        recordInvalid = true;
        invalidateSelf();
    }

    /** Recycles the snapshot and clears live backdrop display lists (the window has gone). */
    public void releaseSnapshot() {
        backdropViewRef = null;
        final Bitmap b = snapshot;
        snapshot = null;
        snapshotMatrix = null;
        recordInvalid = true;
        if (Build.VERSION.SDK_INT >= 29) {
            if (fillNode != null) ((RenderNode) fillNode).discardDisplayList();
            if (shapeNode != null) ((RenderNode) shapeNode).discardDisplayList();
        }
        if (b != null && !b.isRecycled()) {
            b.recycle();
        }
    }

    public boolean hasSnapshot() {
        return snapshot != null && !snapshot.isRecycled();
    }

    /** Where the drawable's canvas origin is on the screen (the view's location on screen). */
    public void setSourceOffset(int x, int y) {
        if (x != sourceX || y != sourceY) {
            sourceX = x;
            sourceY = y;
            recordInvalid = true;
            invalidateSelf();
        }
    }

    /** The corners: continuous ones of {@code top} at the top and {@code bottom} at the bottom (pixels). */
    public void setRadii(float top, float bottom) {
        if (top != radiusTop || bottom != radiusBottom) {
            radiusTop = top;
            radiusBottom = bottom;
            updatePath();
            recordInvalid = true;
            invalidateSelf();
        }
    }

    /** The panel's color where no glass draws (the blur fallback lays it over the frosted backdrop, alpha kept). */
    public void setFallbackColor(int color) {
        if (fallbackColor != color) {
            fallbackColor = color;
            invalidateSelf();
        }
    }

    /** The dim the window lays over the screen, which the glass sees under itself. */
    public void setDimColor(int color) {
        if (dimColor != color) {
            dimColor = color;
            recordInvalid = true;
            invalidateSelf();
        }
    }

    /** A chromatic tint of the glass (UIGlassEffect.tintColor); 0 or a neutral color: the glass's own face. */
    public void setTintColor(int color) {
        if (tintColor != color) {
            tintColor = color;
            recordInvalid = true;
            invalidateSelf();
        }
    }

    public void setShadow(boolean shadow) {
        this.shadow = shadow;
    }

    @Override
    protected void onBoundsChange(@NonNull Rect bounds) {
        shape.set(bounds);
        shapeF.set(bounds);
        updatePath();
        recordInvalid = true;
    }

    private void updatePath() {
        final float h = Math.max(1f, shapeF.height());
        final float w = Math.max(1f, shapeF.width());
        final float maxR = Math.min(w, h) * 0.5f;
        float top = Math.max(0f, Math.min(radiusTop, maxR));
        float bottom = Math.max(0f, Math.min(radiusBottom, maxR));
        if (top + bottom > h) {
            final float k = h / (top + bottom);
            top *= k;
            bottom *= k;
        }
        radii[0] = radii[1] = radii[2] = radii[3] = top;
        radii[4] = radii[5] = radii[6] = radii[7] = bottom;
        LiquidumShape.buildCapsulePath(path, shapeF, top, bottom);
    }

    @Override
    public void draw(@NonNull Canvas canvas) {
        if (shape.isEmpty() || drawingLiveBackdrop) {
            return;
        }
        final View liveView = getLiveBackdropView();
        final boolean hasBackdrop = liveView != null || hasSnapshot();
        final boolean liquid = isLiquid() && hasBackdrop && canvas.isHardwareAccelerated();
        if (shadow) {
            drawShadow(canvas);
        }
        if (liquid && Build.VERSION.SDK_INT >= 33) {
            drawLiquid(canvas, liveView);
            return;
        }
        if (liveView != null && Build.VERSION.SDK_INT >= 31 && canvas.isHardwareAccelerated()) {
            drawLiveFrostedFallback(canvas, liveView);
            return;
        }
        if (hasSnapshot()) {
            canvas.save();
            canvas.clipPath(path);
            canvas.translate(-sourceX, -sourceY);
            if (snapshotMatrix != null) {
                canvas.concat(snapshotMatrix);
            }
            bitmapPaint.setAlpha(alpha);
            canvas.drawBitmap(snapshot, 0, 0, bitmapPaint);
            canvas.restore();
            if (Color.alpha(dimColor) != 0) {
                fillPaint.setColor(Theme.multAlpha(dimColor, alpha / 255f));
                canvas.drawPath(path, fillPaint);
            }
            fillPaint.setColor(Theme.multAlpha(fallbackColor, alpha / 255f));
            canvas.drawPath(path, fillPaint);
            LiquidumShape.drawRimFallback(canvas, path, rimPaint, Theme.isCurrentThemeDark(), alpha / 255f);
            return;
        }
        // the color alone, opaque
        fillPaint.setColor(Theme.multAlpha(fallbackColor | 0xFF000000, alpha / 255f));
        canvas.drawPath(path, fillPaint);
        LiquidumShape.drawRimFallback(canvas, path, rimPaint, Theme.isCurrentThemeDark(), alpha / 255f);
    }

    /** NeoUI's glass shadow (glass_render.dart, appearance.dart): 8pt down, sigma 16.4pt, by the glass's height. */
    private void drawShadow(Canvas canvas) {
        if (Build.VERSION.SDK_INT < 28) {
            return;
        }
        final float d = Math.max(AndroidUtilities.density, 0.1f);
        final float h = Math.min(shape.width(), shape.height()) / d;
        final float t = Math.max(0, Math.min(112, h - 48)) / 2240f;
        final boolean dark = Theme.isCurrentThemeDark();
        final float strength = dark ? (0.4f - 3 * t) * 0.093f : (0.5f - 5 * t) * (0.093f + 0.966f * 0.3f);
        final float sigma = 16.4f * d;
        shadowPaint.setShadowLayer(Math.max(1f, (sigma - 0.5f) / 0.57735f), 0, 8 * d,
                Theme.multAlpha(0xFF000000, strength * alpha / 255f));
        canvas.save();
        // the shadow only outside the glass: the glass lets its backdrop through
        if (Build.VERSION.SDK_INT >= 26) {
            canvas.clipOutPath(path);
        }
        canvas.drawPath(path, shadowPaint);
        canvas.restore();
    }

    private void ensureNodes() {
        if (Build.VERSION.SDK_INT < 29) {
            return;
        }
        if (fillNode == null) {
            fillNode = new RenderNode("LiquidumSurfaceFill");
            final RenderNode node = new RenderNode("LiquidumSurface");
            shapeNode = node;
            outline = new Outline();
            node.setClipToOutline(true);
            node.setClipToBounds(true);
        }
    }

    private void updateNodeOutline(RenderNode node, int w, int h) {
        final Outline o = (Outline) outline;
        final float top = radii[0], bottom = radii[4];
        LiquidumShape.applyOutline(o, w, h, top, bottom, localPath);
        node.setOutline(o);
        node.setClipToOutline(true);
    }

    private void recordBackdrop(@NonNull RenderNode fill, @Nullable View liveView) {
        final Canvas c = fill.beginRecording();
        c.save();
        if (liveView != null) {
            liveView.getLocationOnScreen(backdropLoc);
            final float dx = backdropLoc[0] - (shape.left + sourceX);
            final float dy = backdropLoc[1] - (shape.top + sourceY);
            c.translate(dx, dy);
            drawingLiveBackdrop = true;
            try {
                liveView.draw(c);
            } catch (Throwable ignore) {
            } finally {
                drawingLiveBackdrop = false;
            }
        } else if (hasSnapshot()) {
            c.translate(-(shape.left + sourceX), -(shape.top + sourceY));
            if (snapshotMatrix != null) {
                c.concat(snapshotMatrix);
            }
            bitmapPaint.setAlpha(255);
            c.drawBitmap(snapshot, 0, 0, bitmapPaint);
        }
        c.restore();
        if (Color.alpha(dimColor) != 0) {
            c.drawColor(dimColor);
        }
        fill.endRecording();
    }

    private void drawLiveFrostedFallback(@NonNull Canvas canvas, @NonNull View liveView) {
        if (Build.VERSION.SDK_INT < 31) {
            return;
        }
        ensureNodes();
        final RenderNode fill = (RenderNode) fillNode;
        final RenderNode node = (RenderNode) shapeNode;
        final int w = shape.width(), h = shape.height();
        fill.setPosition(0, 0, w, h);
        node.setPosition(0, 0, w, h);
        updateNodeOutline(node, w, h);

        final float blurPx = Math.max(1f, AndroidUtilities.dpf2(LIVE_BLUR_DP));
        if (liveBlurEffect == null || Math.abs(liveBlurRadiusPx - blurPx) > 0.25f) {
            liveBlurRadiusPx = blurPx;
            liveBlurEffect = RenderEffect.createBlurEffect(blurPx, blurPx, Shader.TileMode.CLAMP);
        }
        fill.setRenderEffect((RenderEffect) liveBlurEffect);
        recordBackdrop(fill, liveView);

        final Canvas c = node.beginRecording();
        c.drawRenderNode(fill);
        c.drawColor(fallbackColor);
        node.endRecording();

        node.setAlpha(alpha / 255f);
        canvas.save();
        canvas.translate(shape.left, shape.top);
        canvas.drawRenderNode(node);
        canvas.restore();
        LiquidumShape.drawRimFallback(canvas, path, rimPaint, Theme.isCurrentThemeDark(), alpha / 255f);
    }

    private void drawLiquid(@NonNull Canvas canvas, @Nullable View liveView) {
        if (Build.VERSION.SDK_INT < 33) {
            return;
        }
        ensureNodes();
        final RenderNode fill = (RenderNode) fillNode;
        final RenderNode node = (RenderNode) shapeNode;
        if (effect == null) {
            effect = new LiquidGlassEffect(fill);
        }
        final boolean dark = Theme.isCurrentThemeDark();
        final boolean live = liveView != null;
        if (live || recordInvalid || dark != recordedDark || !node.hasDisplayList()) {
            recordInvalid = false;
            recordedDark = dark;
            final int w = shape.width(), h = shape.height();
            fill.setPosition(0, 0, w, h);
            node.setPosition(0, 0, w, h);
            updateNodeOutline(node, w, h);

            final LiquidGlassEffect glassEffect = (LiquidGlassEffect) effect;
            glassEffect.setBackdropBlurRadius(live ? AndroidUtilities.dpf2(LIVE_BLUR_DP) : 0f);
            final float top = radii[0], bottom = radii[4];
            glassEffect.update(
                    w, h, 0, 0,
                    top, top, bottom, bottom,
                    LiquidumShape.thicknessPx(w, h, AndroidUtilities.dp(LiquidumShape.DEFAULT_THICKNESS_DP)),
                    0, 0,
                    tintColor,
                    0, 0, 1);

            recordBackdrop(fill, liveView);

            final Canvas c = node.beginRecording();
            c.drawRenderNode(fill);
            node.endRecording();
        }
        node.setAlpha(alpha / 255f);
        canvas.save();
        canvas.translate(shape.left, shape.top);
        canvas.drawRenderNode(node);
        canvas.restore();
    }

    @Override
    public void setAlpha(int alpha) {
        if (this.alpha != alpha) {
            this.alpha = alpha;
            invalidateSelf();
        }
    }

    @Override
    public int getAlpha() {
        return alpha;
    }

    @Override
    public void setColorFilter(@Nullable ColorFilter colorFilter) {
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }

    @Override
    public boolean getPadding(@NonNull Rect padding) {
        padding.set(0, 0, 0, 0);
        return false;
    }
}
