/*
 * Part of iGram's Liquidum port: the round glass handle under NeoUI's caret (user rule 2026-12-24: "|" caret with
 * the circular glass handle, applied to every text field). Lit as NeoUI's small lens (lens.frag's highlight: the
 * edge facing down-right lit, the one facing up-left shaded) over a frosted face, with the bar's lens shadow.
 */
package org.telegram.ui.Components.liquidum;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.telegram.messenger.AndroidUtilities;

/**
 * A text selection handle drawn as a small round glass: the insertion handle centered under the caret, the selection
 * handles beside it (Android places a left handle by its right three quarters and a right one by its left quarter, so
 * the circle is drawn there). A popup window can't read what is behind it, so the glass is the lens's look without
 * refraction: a frosted face of the accent, its rim light and its soft shadow. Shaders are made on bounds change only.
 */
public class LiquidumHandleDrawable extends Drawable {

    public static final int CENTER = 0;
    public static final int LEFT = 1;
    public static final int RIGHT = 2;

    private final int kind;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shadow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private int color;
    private final int size;

    public LiquidumHandleDrawable(int kind, int color) {
        this.kind = kind;
        this.size = AndroidUtilities.dp(22);
        rim.setStyle(Paint.Style.STROKE);
        rim.setStrokeWidth(AndroidUtilities.dpf2(1f));
        shadow.setColor(0);
        setColor(color);
    }

    public void setColor(int color) {
        this.color = color;
        fill.setColor(color);
        // the bar lens's shadow: 7pt down, sigma 5.49pt, strength 0.1086 (lens_material.glsl)
        shadow.setShadowLayer(AndroidUtilities.dpf2(5.49f) / 0.57735f, 0, AndroidUtilities.dpf2(2f), 0x1C000000);
        shadow.setColor(0x01000000);
        onBoundsChange(getBounds());
        invalidateSelf();
    }

    @Override
    protected void onBoundsChange(@NonNull Rect bounds) {
        super.onBoundsChange(bounds);
        if (bounds.isEmpty()) {
            return;
        }
        final float r = radius(bounds);
        final float cx = centerX(bounds), cy = centerY(bounds);
        // up-left shaded, down-right lit: the small lens's highlight (light from up-left at equal amounts, |n·l|)
        rim.setShader(new LinearGradient(cx - r, cy - r, cx + r, cy + r,
            new int[]{0xB0FFFFFF, 0x10FFFFFF, 0x10FFFFFF, 0x90FFFFFF},
            new float[]{0f, 0.35f, 0.65f, 1f}, Shader.TileMode.CLAMP));
        // the face: the accent, lifted toward white at the top as the lens's tone over a bright backdrop
        fill.setShader(new LinearGradient(cx, cy - r, cx, cy + r,
            new int[]{blend(color, 0xFFFFFFFF, 0.28f), color, blend(color, 0xFF000000, 0.08f)},
            new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
    }

    private static int blend(int a, int b, float t) {
        final int aa = (a >>> 24), ar = (a >> 16) & 0xFF, ag = (a >> 8) & 0xFF, ab = a & 0xFF;
        final int br = (b >> 16) & 0xFF, bg = (b >> 8) & 0xFF, bb = b & 0xFF;
        return (aa << 24) | ((int) (ar + (br - ar) * t) << 16) | ((int) (ag + (bg - ag) * t) << 8) | (int) (ab + (bb - ab) * t);
    }

    private float radius(Rect b) {
        return Math.min(b.width(), b.height()) * 0.5f - AndroidUtilities.dpf2(3);
    }

    private float centerX(Rect b) {
        switch (kind) {
            case LEFT:
                return b.left + b.width() * 0.75f - 0f;
            case RIGHT:
                return b.left + b.width() * 0.25f;
            default:
                return b.exactCenterX();
        }
    }

    private float centerY(Rect b) {
        return b.top + Math.min(b.width(), b.height()) * 0.5f;
    }

    @Override
    public void draw(@NonNull Canvas canvas) {
        final Rect b = getBounds();
        if (b.isEmpty()) {
            return;
        }
        final float r = radius(b) * (kind == CENTER ? 1f : 0.62f);
        final float cx = kind == CENTER ? b.exactCenterX() : centerX(b);
        final float cy = kind == CENTER ? centerY(b) : b.top + r + AndroidUtilities.dpf2(1);
        canvas.drawCircle(cx, cy, r, shadow);
        canvas.drawCircle(cx, cy, r, fill);
        canvas.drawCircle(cx, cy, r - rim.getStrokeWidth() / 2f, rim);
    }

    @Override
    public int getIntrinsicWidth() {
        return size;
    }

    @Override
    public int getIntrinsicHeight() {
        return size;
    }

    @Override
    public void setAlpha(int alpha) {
        fill.setAlpha(alpha);
        rim.setAlpha(alpha);
        invalidateSelf();
    }

    @Override
    public void setColorFilter(@Nullable ColorFilter colorFilter) {
        fill.setColorFilter(colorFilter);
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
