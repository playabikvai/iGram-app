/*
 * This is the source code of Telegram for Android v. 5.x.x.
 * It is licensed under GNU GPL v. 2 or later.
 * You should have received a copy of the license in this archive (see LICENSE).
 *
 * Copyright Nikolai Kudashov, 2013-2018.
 */

package org.telegram.ui.Components;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.PorterDuffXfermode;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.util.StateSet;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.animation.Interpolator;

import android.view.ViewGroup;
import android.widget.FrameLayout;

import androidx.annotation.Keep;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.BaseCell;
import org.telegram.ui.Components.liquidum.GlassSpring;
import org.telegram.ui.Components.liquidum.LensFlex;
import org.telegram.ui.Components.liquidum.LensLift;
import org.telegram.ui.Components.liquidum.LiquidLensRenderer;

import me.vkryl.android.animator.BoolAnimator;

import uz.unnarsx.cherrygram.core.configs.CherrygramAppearanceConfig;
import uz.unnarsx.cherrygram.core.configs.CherrygramChatsConfig;

public class Switch extends View implements Theme.Colorable {

    @Override
    public void updateColors() {
        colorSet = 0; // the ripple color is re-read from the theme on the next press
    }
    private final BoolAnimator animatorIconVisibility = new BoolAnimator(this, CubicBezierInterpolator.EASE_OUT_QUINT, 380L, true);

    private RectF rectF;

    private float progress;
    private ObjectAnimator checkAnimator;
    private ObjectAnimator iconAnimator;

    private boolean attachedToWindow;
    private boolean isChecked;
    private Paint paint;
    private Paint paint2;
    private Paint paint3;
    private Paint paint4;
    private Paint paint5;

    private int drawIconType;
    private float iconProgress = 1.0f;

    private OnCheckedChangeListener onCheckedChangeListener;

    private int trackColorKey = Theme.key_fill_RedNormal;
    private int trackCheckedColorKey = Theme.key_switch2TrackChecked;
    private int thumbColorKey = Theme.key_windowBackgroundWhite;
    private int thumbCheckedColorKey = Theme.key_windowBackgroundWhite;

    private Drawable iconDrawable;
    private int lastIconColor;

    private boolean drawRipple;
    private RippleDrawable rippleDrawable;
    private Paint ripplePaint;
    private int[] pressedState = new int[]{android.R.attr.state_enabled, android.R.attr.state_pressed};
    private int colorSet;

    private boolean bitmapsCreated;
    private Bitmap[] overlayBitmap;
    private Canvas[] overlayCanvas;
    private Bitmap overlayMaskBitmap;
    private Canvas overlayMaskCanvas;
    private float overlayCx;
    private float overlayCy;
    private float overlayRad;
    private Paint overlayEraserPaint;
    private Paint overlayMaskPaint;

    private Theme.ResourcesProvider resourcesProvider;

    private int overrideColorProgress;

    public interface OnCheckedChangeListener {
        void onCheckedChanged(Switch view, boolean isChecked);
    }

    public Switch(Context context) {
        this(context, null);
    }

    public Switch(Context context, Theme.ResourcesProvider resourcesProvider) {
        super(context);
        this.resourcesProvider = resourcesProvider;
        rectF = new RectF();

        paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint2 = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint3 = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint4 = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint5 = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint2.setStyle(Paint.Style.STROKE);
        paint2.setStrokeCap(Paint.Cap.ROUND);
        paint2.setStrokeWidth(AndroidUtilities.dp(2));

        setHapticFeedbackEnabled(!CherrygramChatsConfig.INSTANCE.getDisableVibration());
        if (Build.VERSION.SDK_INT >= 28) {
            // iGram: iOS knob shadow (hardware-accelerated shadow layers on shapes need API 28+)
            paint3.setShadowLayer(AndroidUtilities.dpf2(2f), 0, AndroidUtilities.dpf2(1f), 0x29000000);
        }
    }

    @Keep
    public void setProgress(float value) {
        if (progress == value) {
            return;
        }
        progress = value;
        if (checkAnimator == null && !igMoving) {
            // a jump (not animated): the glass switch is there at once
            igPos.snap(value);
            igSweep.snap(value);
        }
        invalidate();
    }

    /* iGram: the Liquidum switch (NeoUI's GlassSwitch, engine/controls/switch.dart): UIKit's 63 x 28pt capsule track,
     * a 37 x 24pt white thumb inset 2pt that is the small liquid lens (58 x 38.33pt lifted) on Android 13+; the thumb
     * travels on (452, 44.8), the track sweeps from its off gray to green on (49, 14), the lens lifts on (800, 31) and
     * falls on (209, 19.5), lifted for at least 0.15s by a tap. */
    private static final float IG_W = 63, IG_H = 28, IG_INSET = 2, IG_THUMB_W = 37, IG_THUMB_H = 24;
    private static final float IG_LIFTED_W = 58, IG_LIFTED_H = 38.33f;
    private final GlassSpring igPos = GlassSpring.physical(1, 452, 44.8, 0, 1e-3);
    private final GlassSpring igSweep = GlassSpring.physical(1, 49, 14, 0, 1e-3);
    private final LensLift igLift = new LensLift(800, 31, 209, 19.5, 0, 0.15);
    private final LensFlex igFlex = LensFlex.forWidth(IG_THUMB_W);
    private LiquidLensRenderer igLens;
    private final RectF igRect = new RectF();
    private final Paint igPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private boolean igMoving;
    private long igLastNs;
    private double igClock;
    private float igLastX = Float.NaN;
    private float igVelocity;
    private final Runnable igTick = this::igTick;

    private boolean igGlassStyle() {
        return !CherrygramAppearanceConfig.INSTANCE.getOneUI_SwitchStyle() && overrideColorProgress == 0 && iconDrawable == null;
    }

    private void igWake() {
        if (!igMoving) {
            igMoving = true;
            igLastNs = 0;
            postOnAnimation(igTick);
        }
    }

    private void igTick() {
        final long now = System.nanoTime();
        final double dt = igLastNs == 0 ? 0 : Math.min(0.1, (now - igLastNs) / 1e9);
        igLastNs = now;
        igClock += dt;
        final float x = (float) igPos.value * (IG_W - 2 * IG_INSET - IG_THUMB_W);
        if (!Float.isNaN(igLastX) && dt > 0) {
            igVelocity = (float) ((x - igLastX) / dt);
        }
        igLastX = x;
        igFlex.aim();
        final int slices = Math.max(1, (int) Math.ceil(dt / 0.004));
        final double h = dt / slices;
        for (int i = 0; i < slices; i++) {
            igPos.step(h);
            igSweep.step(h);
            igFlex.advance(h, igVelocity, false);
        }
        final boolean lifting = igLift.tick(igClock);
        invalidate();
        if (attachedToWindow && (lifting || !igPos.isSettled() || !igSweep.isSettled() || !igFlex.isSettled())) {
            postOnAnimation(igTick);
        } else {
            igMoving = false;
            igLastX = Float.NaN;
            igVelocity = 0;
        }
    }

    /** UIKit's switch is 63pt wide: a cell's 39dp slot grows about its center to hold it (its center stays). */
    private void igFitSlot() {
        final ViewGroup.LayoutParams lp = getLayoutParams();
        if (!(lp instanceof FrameLayout.LayoutParams) || CherrygramAppearanceConfig.INSTANCE.getOneUI_SwitchStyle()) {
            return;
        }
        final FrameLayout.LayoutParams flp = (FrameLayout.LayoutParams) lp;
        final int want = AndroidUtilities.dp(IG_W + 2);
        if (flp.width > 0 && flp.width < want && flp.width >= AndroidUtilities.dp(36)) {
            final int grow = (want - flp.width) / 2;
            flp.leftMargin = Math.max(0, flp.leftMargin - grow);
            flp.rightMargin = Math.max(0, flp.rightMargin - grow);
            flp.width = want;
            setLayoutParams(flp);
        }
    }

    private void igDraw(Canvas canvas) {
        final float d = AndroidUtilities.density;
        final float s = Math.min(1f, getMeasuredWidth() / (IG_W * d));
        final float k = d * s;
        final float left = (getMeasuredWidth() - IG_W * k) / 2f;
        final float top = (getMeasuredHeight() - IG_H * k) / 2f;
        final boolean dark = Theme.isCurrentThemeDark();
        final int off = dark ? 0x4DEBEBF5 : 0x4D3C3C43;
        final int on = dark ? 0xFF30D158 : 0xFF34C759;
        final int trackColor = androidx.core.graphics.ColorUtils.blendARGB(off, on, (float) Math.max(0, Math.min(1, igSweep.value)));
        final float enabledAlpha = isEnabled() ? 1f : 0.5f;

        final float pos = (float) igPos.value;
        final float lift = igLift.lift();
        final float growth = Math.max(0f, igLift.growth());
        final float tw = (IG_THUMB_W + (IG_LIFTED_W - IG_THUMB_W) * growth) * igFlex.scaleX();
        final float th = (IG_THUMB_H + (IG_LIFTED_H - IG_THUMB_H) * growth) * igFlex.scaleY();
        final float cx = left + (IG_INSET + IG_THUMB_W / 2f + pos * (IG_W - 2 * IG_INSET - IG_THUMB_W) + igFlex.drift()) * k;
        final float cy = top + IG_H * k / 2f;

        if (lift > 0.001f && Build.VERSION.SDK_INT >= 33 && canvas.isHardwareAccelerated()) {
            if (igLens == null) {
                igLens = new LiquidLensRenderer(LiquidLensRenderer.SMALL, IG_LIFTED_H);
                igLens.setRestPaint(0xFFFFFFFF);
            }
            // the lens's shadow toward a gray from the control's tint (lensShadowColor): black at the switch's tints
            igLens.setShadowColor(0xFF000000);
            final Canvas rc = igLens.beginContent(getMeasuredWidth(), getMeasuredHeight());
            igPaint.setColor(Theme.multAlpha(trackColor, enabledAlpha));
            igRect.set(left, top, left + IG_W * k, top + IG_H * k);
            rc.drawRoundRect(igRect, IG_H * k / 2f, IG_H * k / 2f, igPaint);
            igLens.endContent();
            igLens.drawContent(canvas);
            igRect.set(cx - tw * k / 2f, cy - th * k / 2f, cx + tw * k / 2f, cy + th * k / 2f);
            igLens.draw(canvas, null, igRect, lift, (float) Math.sqrt(igFlex.scaleX() * igFlex.scaleY()), dark,
                Theme.getColor(Theme.key_windowBackgroundWhite, resourcesProvider) | 0xFF000000, enabledAlpha);
            return;
        }
        igPaint.setColor(Theme.multAlpha(trackColor, enabledAlpha));
        igRect.set(left, top, left + IG_W * k, top + IG_H * k);
        canvas.drawRoundRect(igRect, IG_H * k / 2f, IG_H * k / 2f, igPaint);
        // the resting thumb: white, with UIKit's soft shadow (paint3)
        igRect.set(cx - tw * k / 2f, cy - th * k / 2f, cx + tw * k / 2f, cy + th * k / 2f);
        paint3.setColor(Theme.multAlpha(0xFFFFFFFF, enabledAlpha));
        canvas.drawRoundRect(igRect, igRect.height() / 2f, igRect.height() / 2f, paint3);
    }

    @Keep
    public float getProgress() {
        return progress;
    }

    @Keep
    public void setIconProgress(float value) {
        if (iconProgress == value) {
            return;
        }
        iconProgress = value;
        invalidate();
    }

    @Keep
    public float getIconProgress() {
        return iconProgress;
    }

    private void cancelCheckAnimator() {
        if (checkAnimator != null) {
            checkAnimator.cancel();
            checkAnimator = null;
        }
    }

    private void cancelIconAnimator() {
        if (iconAnimator != null) {
            iconAnimator.cancel();
            iconAnimator = null;
        }
    }

    public void setDrawIconType(int type) {
        drawIconType = type;
    }

    public void setDrawRipple(boolean value) {
        if (Build.VERSION.SDK_INT < 21 || value == drawRipple) {
            return;
        }
        drawRipple = value;

        if (rippleDrawable == null) {
            ripplePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            ripplePaint.setColor(0xffffffff);
            Drawable maskDrawable;
            if (Build.VERSION.SDK_INT >= 23) {
                maskDrawable = null;
            } else {
                maskDrawable = new Drawable() {
                    @Override
                    public void draw(Canvas canvas) {
                        android.graphics.Rect bounds = getBounds();
                        canvas.drawCircle(bounds.centerX(), bounds.centerY(), AndroidUtilities.dp(18), ripplePaint);
                    }

                    @Override
                    public void setAlpha(int alpha) {

                    }

                    @Override
                    public void setColorFilter(ColorFilter colorFilter) {

                    }

                    @Override
                    public int getOpacity() {
                        return PixelFormat.UNKNOWN;
                    }
                };
            }
            ColorStateList colorStateList = new ColorStateList(
                new int[][]{StateSet.WILD_CARD},
                new int[]{0}
            );
            rippleDrawable = new BaseCell.RippleDrawableSafe(colorStateList, null, maskDrawable);
            if (Build.VERSION.SDK_INT >= 23) {
                rippleDrawable.setRadius(AndroidUtilities.dp(18));
            }
            rippleDrawable.setCallback(this);
        }
        if (isChecked && colorSet != 2 || !isChecked && colorSet != 1) {
            int color = Theme.getColor(isChecked ? Theme.key_switchTrackBlueSelectorChecked : Theme.key_switchTrackBlueSelector, resourcesProvider);
            color = processColor(color);
            ColorStateList colorStateList = new ColorStateList(
                new int[][]{StateSet.WILD_CARD},
                new int[]{color}
            );
            rippleDrawable.setColor(colorStateList);
            colorSet = isChecked ? 2 : 1;
        }
        if (Build.VERSION.SDK_INT >= 28 && value) {
            rippleDrawable.setHotspot(isChecked ? 0 : AndroidUtilities.dp(100), AndroidUtilities.dp(18));
        }
        rippleDrawable.setState(value ? pressedState : StateSet.NOTHING);
        invalidate();
    }

    @Override
    protected boolean verifyDrawable(Drawable who) {
        return super.verifyDrawable(who) || rippleDrawable != null && who == rippleDrawable;
    }

    protected int processColor(int color) {
        return color;
    }

    public void setColors(int track, int trackChecked, int thumb, int thumbChecked) {
        trackColorKey = track;
        trackCheckedColorKey = trackChecked;
        thumbColorKey = thumb;
        thumbCheckedColorKey = thumbChecked;
    }

    private void animateToCheckedState(boolean newCheckedState) {
        // iGram: the glass switch's own motion (a tap lifts the lens, the thumb travels, the track sweeps)
        igPos.target = newCheckedState ? 1 : 0;
        igSweep.target = newCheckedState ? 1 : 0;
        igLift.down(Double.NaN);
        igLift.up(Double.NaN);
        igWake();
        checkAnimator = ObjectAnimator.ofFloat(this, "progress", newCheckedState ? 1 : 0);
        checkAnimator.setDuration(200);

        Interpolator interpolator = CubicBezierInterpolator.EASE_OUT_QUINT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && ValueAnimator.getDurationScale() >= 1f) {
            interpolator = CubicBezierInterpolator.EASE_OUT_BACK;
        }
        checkAnimator.setInterpolator(interpolator);

        checkAnimator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                checkAnimator = null;
            }
        });
        checkAnimator.start();
    }

    private void animateIcon(boolean newCheckedState) {
        iconAnimator = ObjectAnimator.ofFloat(this, "iconProgress", newCheckedState ? 1 : 0);
        iconAnimator.setDuration(200);
        iconAnimator.setInterpolator(Easings.easeInOutQuad);
        iconAnimator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                iconAnimator = null;
            }
        });
        iconAnimator.start();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        attachedToWindow = true;
        igFitSlot();
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        attachedToWindow = false;
    }

    public void setOnCheckedChangeListener(OnCheckedChangeListener listener) {
        onCheckedChangeListener = listener;
    }

    public void setChecked(boolean checked, boolean animated) {
        setChecked(checked, drawIconType, animated);
    }

    public void setChecked(boolean checked, int iconType, boolean animated) {
        if (checked != isChecked) {
            isChecked = checked;
            if (attachedToWindow && animated) {
                if (!CherrygramChatsConfig.INSTANCE.getDisableVibration()) vibrateChecked();
                animateToCheckedState(checked);
            } else {
                cancelCheckAnimator();
                setProgress(checked ? 1.0f : 0.0f);
            }
            if (onCheckedChangeListener != null) {
                onCheckedChangeListener.onCheckedChanged(this, checked);
            }
        }
        setDrawIconType(iconType, animated);
    }

    public void setIcon(int icon) {
        if (icon != 0) {
            iconDrawable = getResources().getDrawable(icon).mutate();
            if (iconDrawable != null) {
                iconDrawable.setColorFilter(new PorterDuffColorFilter(lastIconColor = Theme.getColor(isChecked ? trackCheckedColorKey : trackColorKey, resourcesProvider), PorterDuff.Mode.MULTIPLY));
            }
        } else {
            iconDrawable = null;
        }
        invalidate();
    }

    public void setIconVisible(boolean visible, boolean animated) {
        animatorIconVisibility.setValue(visible, animated);
    }

    public void setDrawIconType(int iconType, boolean animated) {
        if (drawIconType != iconType) {
            drawIconType = iconType;
            if (attachedToWindow && animated) {
                animateIcon(iconType == 0);
            } else {
                cancelIconAnimator();
                setIconProgress(iconType == 0 ? 1.0f : 0.0f);
            }
        }
    }

    public boolean hasIcon() {
        return iconDrawable != null;
    }

    public boolean isChecked() {
        return isChecked;
    }

    public void setOverrideColor(int override) {
        if (overrideColorProgress == override) {
            return;
        }
        if (overlayBitmap == null) {
            try {
                overlayBitmap = new Bitmap[2];
                overlayCanvas = new Canvas[2];
                for (int a = 0; a < 2; a++) {
                    overlayBitmap[a] = Bitmap.createBitmap(getMeasuredWidth(), getMeasuredHeight(), Bitmap.Config.ARGB_8888);
                    overlayCanvas[a] = new Canvas(overlayBitmap[a]);
                }
                overlayMaskBitmap = Bitmap.createBitmap(getMeasuredWidth(), getMeasuredHeight(), Bitmap.Config.ARGB_8888);
                overlayMaskCanvas = new Canvas(overlayMaskBitmap);

                overlayEraserPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
                overlayEraserPaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.CLEAR));

                overlayMaskPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
                overlayMaskPaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_OUT));
                bitmapsCreated = true;
            } catch (Throwable e) {
                return;
            }
        }
        if (!bitmapsCreated) {
            return;
        }
        overrideColorProgress = override;
        overlayCx = 0;
        overlayCy = 0;
        overlayRad = 0;
        invalidate();
    }

    public void setOverrideColorProgress(float cx, float cy, float rad) {
        overlayCx = cx;
        overlayCy = cy;
        overlayRad = rad;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (getVisibility() != VISIBLE) {
            return;
        }
        if (igGlassStyle()) {
            igDraw(canvas);
            return;
        }

        int x;
        float y;
        int tx;
        int width = AndroidUtilities.dp(30.5F);
        int thumb;

        if (CherrygramAppearanceConfig.INSTANCE.getOneUI_SwitchStyle()) {
            thumb = AndroidUtilities.dp(17.5F);
            x = (getMeasuredWidth() - width) / 2;
            y = getMeasuredHeight() / 2 - thumb / 2;

            float start = x + thumb / 2f + AndroidUtilities.dp(1);
            float end = x + width - thumb / 2f + AndroidUtilities.dp(2);

            tx = (int) (start + (end - start) * progress);
        } else {
            thumb = AndroidUtilities.dp(20);
            x = (getMeasuredWidth() - width) / 2;
            y = (getMeasuredHeight() - AndroidUtilities.dpf2(14)) / 2;

            tx = x + AndroidUtilities.dp(7) + (int) (AndroidUtilities.dp(17) * progress);
        }

        int ty = getMeasuredHeight() / 2;


        int color1;
        int color2;
        int color3;
        int color4;
        int color5;
        float colorProgress;
        int r1;
        int r2;
        int g1;
        int g2;
        int b1;
        int b2;
        int a1;
        int a2;
        int red;
        int green;
        int blue;
        int alpha;
        int color;

        for (int a = 0; a < 2; a++) {
            if (a == 1 && overrideColorProgress == 0) {
                continue;
            }
            Canvas canvasToDraw = a == 0 ? canvas : overlayCanvas[0];

            if (a == 1) {
                overlayBitmap[0].eraseColor(0);
                paint.setColor(0xff000000);
                overlayMaskCanvas.drawRect(0, 0, overlayMaskBitmap.getWidth(), overlayMaskBitmap.getHeight(), paint);
                overlayMaskCanvas.drawCircle(overlayCx - getX(), overlayCy - getY(), overlayRad, overlayEraserPaint);
            }
            if (overrideColorProgress == 1) {
                colorProgress = a == 0 ? 0 : 1;
            } else if (overrideColorProgress == 2) {
                colorProgress = a == 0 ? 1 : 0;
            } else {
                colorProgress = progress;
            }

            color1 = processColor(Theme.getColor(trackColorKey, resourcesProvider));
            color2 = processColor(Theme.getColor(trackCheckedColorKey, resourcesProvider));
            color3 = processColor(Theme.getColor(Theme.key_alwaysWhite, resourcesProvider));
            color4 = processColor(Theme.getColor(Theme.key_alwaysGray, resourcesProvider));
            color5 = processColor(Theme.getColor(Theme.key_alwaysGrayDarkTheme, resourcesProvider));

            if (a == 0 && iconDrawable != null && lastIconColor != (isChecked ? color2 : color1)) {
                iconDrawable.setColorFilter(new PorterDuffColorFilter(lastIconColor = (isChecked ? color2 : color1), PorterDuff.Mode.MULTIPLY));
            }

            r1 = Color.red(color1);
            r2 = Color.red(color2);
            g1 = Color.green(color1);
            g2 = Color.green(color2);
            b1 = Color.blue(color1);
            b2 = Color.blue(color2);
            a1 = Color.alpha(color1);
            a2 = Color.alpha(color2);

            red = (int) (r1 + (r2 - r1) * colorProgress);
            green = (int) (g1 + (g2 - g1) * colorProgress);
            blue = (int) (b1 + (b2 - b1) * colorProgress);
            alpha = (int) (a1 + (a2 - a1) * colorProgress);
            color = ((alpha & 0xff) << 24) | ((red & 0xff) << 16) | ((green & 0xff) << 8) | (blue & 0xff);
            paint.setColor(color);
            paint2.setColor(color);
            paint3.setColor(color3);
            paint4.setColor(color4);
            paint5.setColor(color5);

            if (CherrygramAppearanceConfig.INSTANCE.getOneUI_SwitchStyle()) {
                rectF.set(x, y, getMeasuredWidth(), getMeasuredHeight() / 2 + thumb / 2);
                if (!isChecked && Color.alpha(color) < 255) {
                    Paint grayPaint = Theme.isCurrentThemeDark() || Theme.isCurrentThemeNight() ? paint5 : paint4;
                    canvasToDraw.drawRoundRect(rectF, AndroidUtilities.dpf2(11), AndroidUtilities.dpf2(11), grayPaint);
                    canvasToDraw.drawCircle(tx, ty, AndroidUtilities.dpf2(11), grayPaint);
                }
                canvasToDraw.drawRoundRect(rectF, AndroidUtilities.dpf2(11), AndroidUtilities.dpf2(11), paint);
                canvasToDraw.drawCircle(tx, ty, AndroidUtilities.dpf2(11), paint);
            } else {
                rectF.set(x, y, x + width, y + AndroidUtilities.dpf2(14));
                canvasToDraw.drawRoundRect(rectF, AndroidUtilities.dpf2(7), AndroidUtilities.dpf2(7), paint);
                canvasToDraw.drawCircle(tx, ty, AndroidUtilities.dpf2(10), paint);
            }

            if (a == 0 && rippleDrawable != null) {
                rippleDrawable.setBounds(tx - AndroidUtilities.dp(18), ty - AndroidUtilities.dp(18), tx + AndroidUtilities.dp(18), ty + AndroidUtilities.dp(18));
                rippleDrawable.draw(canvasToDraw);
            } else if (a == 1) {
                canvasToDraw.drawBitmap(overlayMaskBitmap, 0, 0, overlayMaskPaint);
            }
        }
        if (overrideColorProgress != 0) {
            canvas.drawBitmap(overlayBitmap[0], 0, 0, null);
        }

        for (int a = 0; a < 2; a++) {
            if (a == 1 && overrideColorProgress == 0) {
                continue;
            }
            Canvas canvasToDraw = a == 0 ? canvas : overlayCanvas[1];

            if (a == 1) {
                overlayBitmap[1].eraseColor(0);
            }
            if (overrideColorProgress == 1) {
                colorProgress = a == 0 ? 0 : 1;
            } else if (overrideColorProgress == 2) {
                colorProgress = a == 0 ? 1 : 0;
            } else {
                colorProgress = progress;
            }

            color1 = Theme.getColor(thumbColorKey, resourcesProvider);
            color2 = processColor(Theme.getColor(thumbCheckedColorKey, resourcesProvider));
            r1 = Color.red(color1);
            r2 = Color.red(color2);
            g1 = Color.green(color1);
            g2 = Color.green(color2);
            b1 = Color.blue(color1);
            b2 = Color.blue(color2);
            a1 = Color.alpha(color1);
            a2 = Color.alpha(color2);

            red = (int) (r1 + (r2 - r1) * colorProgress);
            green = (int) (g1 + (g2 - g1) * colorProgress);
            blue = (int) (b1 + (b2 - b1) * colorProgress);
            alpha = (int) (a1 + (a2 - a1) * colorProgress);
            paint.setColor(((alpha & 0xff) << 24) | ((red & 0xff) << 16) | ((green & 0xff) << 8) | (blue & 0xff));

            if (CherrygramAppearanceConfig.INSTANCE.getOneUI_SwitchStyle()) {
                canvasToDraw.drawCircle(tx, ty, AndroidUtilities.dp(9.5F), paint3);
            } else {
                canvasToDraw.drawCircle(tx, ty, AndroidUtilities.dp(8), paint);
            }

            if (a == 0) {
                if (iconDrawable != null) {
                    final float factor = animatorIconVisibility.getFloatValue();
                    if (factor > 0) {
                        final boolean needScale = factor < 1;
                        if (needScale) {
                            canvas.save();
                            canvas.scale(factor, factor, tx, ty);
                        }
                        iconDrawable.setBounds(tx - iconDrawable.getIntrinsicWidth() / 2, ty - iconDrawable.getIntrinsicHeight() / 2, tx + iconDrawable.getIntrinsicWidth() / 2, ty + iconDrawable.getIntrinsicHeight() / 2);
                        iconDrawable.draw(canvasToDraw);
                        if (needScale) {
                            canvas.restore();
                        }
                    }
                } else if (drawIconType == 1) {
                    tx -= AndroidUtilities.dp(10.8f) - AndroidUtilities.dp(1.3f) * progress;
                    ty -= AndroidUtilities.dp(8.5f) - AndroidUtilities.dp(0.5f) * progress;
                    int startX2 = (int) AndroidUtilities.dpf2(4.6f) + tx;
                    int startY2 = (int) (AndroidUtilities.dpf2(9.5f) + ty);
                    int endX2 = startX2 + AndroidUtilities.dp(2);
                    int endY2 = startY2 + AndroidUtilities.dp(2);

                    int startX = (int) AndroidUtilities.dpf2(7.5f) + tx;
                    int startY = (int) AndroidUtilities.dpf2(5.4f) + ty;
                    int endX = startX + AndroidUtilities.dp(7);
                    int endY = startY + AndroidUtilities.dp(7);

                    startX = (int) (startX + (startX2 - startX) * progress);
                    startY = (int) (startY + (startY2 - startY) * progress);
                    endX = (int) (endX + (endX2 - endX) * progress);
                    endY = (int) (endY + (endY2 - endY) * progress);
                    canvasToDraw.drawLine(startX, startY, endX, endY, paint2);

                    startX = (int) AndroidUtilities.dpf2(7.5f) + tx;
                    startY = (int) AndroidUtilities.dpf2(12.5f) + ty;
                    endX = startX + AndroidUtilities.dp(7);
                    endY = startY - AndroidUtilities.dp(7);
                    canvasToDraw.drawLine(startX, startY, endX, endY, paint2);
                } else if (drawIconType == 2 || iconAnimator != null) {
                    paint2.setAlpha((int) (255 * (1.0f - iconProgress)));
                    canvasToDraw.drawLine(tx, ty, tx, ty - AndroidUtilities.dp(5), paint2);
                    canvasToDraw.save();
                    canvasToDraw.rotate(-90 * iconProgress, tx, ty);
                    canvasToDraw.drawLine(tx, ty, tx + AndroidUtilities.dp(4), ty, paint2);
                    canvasToDraw.restore();
                }
            }
            if (a == 1) {
                canvasToDraw.drawBitmap(overlayMaskBitmap, 0, 0, overlayMaskPaint);
            }
        }
        if (overrideColorProgress != 0) {
            canvas.drawBitmap(overlayBitmap[1], 0, 0, null);
        }
    }

    @Override
    public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        info.setClassName("android.widget.Switch");
        info.setCheckable(true);
        info.setChecked(isChecked);
        //info.setContentDescription(isChecked ? LocaleController.getString(R.string.NotificationsOn) : LocaleController.getString(R.string.NotificationsOff));
    }

    private void vibrateChecked() {
        // iGram: light iOS tick that respects the system touch-feedback setting
        ply.igram.design.IGramHaptics.selection(this);
    }
}
