/*
 * Part of iGram's Liquidum port: a view's background as a lone piece of NeoUI glass (a GlassButton's circle or
 * capsule), centered in the view at its own size (UIKit's 44pt bar buttons inside 48dp-wide, bar-tall menu items).
 */
package org.telegram.ui.Components.liquidum;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.blur3.drawable.BlurredBackgroundDrawable;

/**
 * Wraps a {@link BlurredBackgroundDrawable} (Liquidum glass on Android 13+, frosted glass before) and gives it the
 * centered bounds of a circle ({@code width} 0) or a capsule of the given size; the view's pressed state and hotspot go
 * to it, so the glass takes NeoUI's GlassPress. Before Android 13 (no Liquidum glass, hence no press), a soft ripple
 * of the same shape shows the press. Nothing is allocated on a frame.
 */
public final class GlassCircleDrawable extends Drawable implements Drawable.Callback {

    /** As the width: a capsule as wide as the view. */
    public static final float FILL_WIDTH = -1;

    private final BlurredBackgroundDrawable glass;
    private final Drawable ripple;
    private final int heightPx;
    private final int widthPx;
    private final Rect inner = new Rect();
    private boolean parentClipDisabled;

    /**
     * @param glass    the glass, made by the screen's factory for the view this is the background of
     * @param sizeDp   the glass's height (its diameter for a circle)
     * @param widthDp  its width for a capsule, 0 for a circle, {@link #FILL_WIDTH} for a capsule as wide as the view
     * @param rippleColor the press ripple's color before Android 13 (0: none)
     */
    public GlassCircleDrawable(@NonNull BlurredBackgroundDrawable glass, float sizeDp, float widthDp, int rippleColor) {
        this.glass = glass;
        this.heightPx = AndroidUtilities.dp(sizeDp);
        this.widthPx = widthDp < 0 ? -1 : widthDp > 0 ? AndroidUtilities.dp(widthDp) : heightPx;
        glass.setPadding(0);
        glass.setClipToOutline(true);
        glass.setRadius(LiquidumShape.clampRadius(widthPx < 0 ? heightPx : widthPx, heightPx, heightPx / 2f));
        glass.setCallback(this);
        if (Build.VERSION.SDK_INT < 33 && rippleColor != 0) {
            ripple = Theme.createRadSelectorDrawable(rippleColor, heightPx / 2, heightPx / 2);
            ripple.setCallback(this);
        } else {
            ripple = null;
        }
    }

    public BlurredBackgroundDrawable getGlass() {
        return glass;
    }

    @Override
    protected void onBoundsChange(@NonNull Rect bounds) {
        final int w = widthPx < 0 ? bounds.width() : Math.min(widthPx, bounds.width());
        final int h = Math.min(heightPx, bounds.height());
        final int l = bounds.left + (bounds.width() - w) / 2;
        final int t = bounds.top + (bounds.height() - h) / 2;
        inner.set(l, t, l + w, t + h);
        glass.setRadius(LiquidumShape.clampRadius(w, h, h / 2f));
        glass.setBounds(inner);
        if (ripple != null) {
            ripple.setBounds(inner);
        }
    }

    private void ensureUnclippedForPress() {
        if (parentClipDisabled) {
            return;
        }
        final Callback cb = getCallback();
        if (cb instanceof View) {
            final View view = (View) cb;
            view.setClipToOutline(false);
            ViewParent parent = view.getParent();
            for (int i = 0; i < 2 && parent instanceof ViewGroup; i++) {
                final ViewGroup group = (ViewGroup) parent;
                group.setClipChildren(false);
                group.setClipToPadding(false);
                parent = group.getParent();
            }
            parentClipDisabled = true;
        }
    }

    @Override
    public void draw(@NonNull Canvas canvas) {
        ensureUnclippedForPress();
        glass.draw(canvas);
        if (ripple != null) {
            ripple.draw(canvas);
        }
    }

    @Override
    public boolean isStateful() {
        return true;
    }

    @Override
    protected boolean onStateChange(@NonNull int[] state) {
        boolean changed = glass.setState(state);
        if (ripple != null) {
            changed |= ripple.setState(state);
        }
        return changed;
    }

    @Override
    public void setHotspot(float x, float y) {
        glass.setHotspot(x, y);
        if (ripple != null) {
            ripple.setHotspot(x, y);
        }
    }

    @Override
    public boolean getPadding(@NonNull Rect padding) {
        padding.set(0, 0, 0, 0);
        return false;
    }

    @Override
    public void setAlpha(int alpha) {
        glass.setAlpha(alpha);
    }

    @Override
    public void setColorFilter(@Nullable ColorFilter colorFilter) {
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }

    public void updateColors() {
        glass.updateColors();
        invalidateSelf();
    }

    @Override
    public void invalidateDrawable(@NonNull Drawable who) {
        invalidateSelf();
    }

    @Override
    public void scheduleDrawable(@NonNull Drawable who, @NonNull Runnable what, long when) {
        scheduleSelf(what, when);
    }

    @Override
    public void unscheduleDrawable(@NonNull Drawable who, @NonNull Runnable what) {
        unscheduleSelf(what);
    }
}
