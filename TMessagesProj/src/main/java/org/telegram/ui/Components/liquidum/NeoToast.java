/*
 * Part of iGram's Liquidum port: NeoUI's NeoToast (toast.dart; NeoUI, MIT License) on Liquidum glass (adapted from
 * Liquidum 1.1.0, MIT License, Copyright (c) 2026 Mohammed AL-Samarraie).
 */
package org.telegram.ui.Components.liquidum;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Outline;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.Interpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.LaunchActivity;

import java.util.ArrayDeque;

/**
 * A short message on a capsule of Liquidum glass at the top of the screen, as NeoUI's NeoToast: an optional icon
 * (18pt, 10pt before the text), the message in 15pt semibold (two lines at most), 20pt in (16 with an icon), 12pt
 * above and below, at least 48pt tall, 16pt from the sides and 8pt under the status bar, 480pt wide at most. It
 * slides down from above the top edge (easeOutBack over 0.52s, the content fading in), stays for its time and slides
 * away (0.32s); swiping it up sends it away sooner, a pull down gives a little and springs back. Toasts wait their
 * turn. Shown over the app's current screen; with no screen of the app showing, a system toast says it instead.
 */
public final class NeoToast {

    public static final int LENGTH_SHORT = 3000;
    public static final int LENGTH_LONG = 4500;

    private static final long SHOW_MS = 520;
    private static final long HIDE_MS = 320;
    private static final long BACK_MS = 260;

    private static final class Request {
        final CharSequence message;
        final int icon;
        final int duration;

        Request(CharSequence message, int icon, int duration) {
            this.message = message;
            this.icon = icon;
            this.duration = duration;
        }
    }

    private static final ArrayDeque<Request> waiting = new ArrayDeque<>();
    @Nullable private static Host showing;

    private NeoToast() {
    }

    public static void show(CharSequence message) {
        show(message, 0, LENGTH_SHORT);
    }

    public static void show(CharSequence message, int iconRes) {
        show(message, iconRes, LENGTH_SHORT);
    }

    /** Shows the toast after any showing or waiting; from any thread. */
    public static void show(CharSequence message, int iconRes, int durationMs) {
        if (TextUtils.isEmpty(message)) {
            return;
        }
        AndroidUtilities.runOnUIThread(() -> {
            waiting.add(new Request(message, iconRes, durationMs));
            if (showing == null) {
                next();
            }
        });
    }

    /** The showing toast slides away and the waiting ones are dropped. */
    public static void dismissAll() {
        AndroidUtilities.runOnUIThread(() -> {
            waiting.clear();
            if (showing != null) {
                showing.dismiss();
            }
        });
    }

    @Nullable
    private static Activity hostActivity() {
        final Activity a = LaunchActivity.instance;
        if (a == null || a.isFinishing() || a.isDestroyed() || a.getWindow() == null) {
            return null;
        }
        return a;
    }

    private static void next() {
        final Request r = waiting.poll();
        if (r == null) {
            return;
        }
        final Activity activity = hostActivity();
        final View decor = activity != null && activity.getWindow() != null ? activity.getWindow().peekDecorView() : null;
        if (!(decor instanceof ViewGroup) || !decor.isAttachedToWindow()) {
            try {
                Toast.makeText(ApplicationLoader.applicationContext, r.message, r.duration > LENGTH_SHORT ? Toast.LENGTH_LONG : Toast.LENGTH_SHORT).show();
            } catch (Throwable ignore) {
            }
            next();
            return;
        }
        final Host host = new Host(activity, r);
        showing = host;
        host.attach((ViewGroup) decor);
    }

    @SuppressLint("ViewConstructor")
    private static final class Host extends FrameLayout {

        private final Request request;
        private final Body body;
        private final ValueAnimator shown = ValueAnimator.ofFloat(0, 1);
        private final ValueAnimator back = ValueAnimator.ofFloat(0, 1);
        private final Interpolator showCurve = new OvershootInterpolator(1.70158f); // Curves.easeOutBack
        private final Interpolator fadeCurve = new DecelerateInterpolator(1f); // Curves.easeOut
        private final Interpolator hideCurve = new DecelerateInterpolator(1.5f); // easeInCubic.flipped
        private final Interpolator backCurve = new DecelerateInterpolator(1.5f); // easeOutCubic
        private final Runnable timeout = this::dismiss;
        private boolean leaving;
        private float progress;
        private float drag;
        private float springFrom;
        private float downY, lastY;
        private boolean tracking;
        private VelocityTracker velocity;
        private final int top;

        Host(Context context, Request request) {
            super(context);
            this.request = request;
            this.top = AndroidUtilities.statusBarHeight + dp(8);
            body = new Body(context, request);
            addView(body, LayoutHelper.createFrame(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.TOP | Gravity.CENTER_HORIZONTAL, 16, 0, 16, 0));
            body.setTranslationY(top);
            setClipChildren(false);

            shown.addUpdateListener(a -> {
                progress = (float) a.getAnimatedValue();
                apply();
            });
            back.addUpdateListener(a -> {
                drag = springFrom * (1 - backCurve.getInterpolation((float) a.getAnimatedValue()));
                apply();
            });
            back.addListener(new AnimatorListenerAdapter() {
                @Override
                public void onAnimationEnd(Animator animation) {
                    if (!leaving) {
                        arm();
                    }
                }
            });
        }

        void attach(ViewGroup decor) {
            // Prefer a live backdrop view behind the toast (API 31+ RenderNode/RenderEffect); fall back to snapshot otherwise.
            View liveUnder = null;
            if (Build.VERSION.SDK_INT >= 31) {
                for (int i = 0, n = decor.getChildCount(); i < n; i++) {
                    final View child = decor.getChildAt(i);
                    if (child != null && child != this && child.getVisibility() == View.VISIBLE && child.getWidth() > 0 && child.getHeight() > 0) {
                        liveUnder = child;
                        break;
                    }
                }
            }
            if (liveUnder != null) {
                body.surface.setBackdropView(liveUnder);
            } else {
                LiquidumSurface.capture((bitmap, matrix) -> body.surface.setSnapshot(bitmap, matrix));
            }
            // over the whole screen (the toast travels from above it), touches pass through outside the capsule
            decor.addView(this, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            body.setAlpha(0f);
            apply();
            shown.setDuration(SHOW_MS);
            shown.setInterpolator(null);
            shown.addListener(new AnimatorListenerAdapter() {
                @Override
                public void onAnimationEnd(Animator animation) {
                    if (!leaving) {
                        arm();
                    }
                }
            });
            shown.start();
            body.announceForAccessibility(request.message);
        }

        private void arm() {
            AndroidUtilities.cancelRunOnUIThread(timeout);
            AndroidUtilities.runOnUIThread(timeout, request.duration);
        }

        void dismiss() {
            if (leaving) {
                return;
            }
            leaving = true;
            AndroidUtilities.cancelRunOnUIThread(timeout);
            back.cancel();
            shown.removeAllListeners();
            shown.cancel();
            final ValueAnimator out = ValueAnimator.ofFloat(progress, 0);
            out.setDuration(HIDE_MS);
            out.setInterpolator(null);
            out.addUpdateListener(a -> {
                progress = (float) a.getAnimatedValue();
                apply();
            });
            out.addListener(new AnimatorListenerAdapter() {
                @Override
                public void onAnimationEnd(Animator animation) {
                    gone();
                }
            });
            out.start();
        }

        private void gone() {
            final ViewGroup parent = (ViewGroup) getParent();
            if (parent != null) {
                parent.removeView(this);
            }
            body.surface.releaseSnapshot();
            if (showing == this) {
                showing = null;
            }
            next();
        }

        private void apply() {
            final float t;
            if (leaving) {
                t = 1 - hideCurve.getInterpolation(1 - progress);
            } else {
                t = showCurve.getInterpolation(progress);
            }
            final float travel = -(top + dp(64)) * (1 - t);
            body.setTranslationY(top + travel + drag);
            body.setAlpha(leaving ? progress : fadeCurve.getInterpolation(progress));
            body.invalidate();
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            final int width = MeasureSpec.getSize(widthMeasureSpec);
            final int maxBody = Math.min(dp(480), width - dp(32));
            body.measure(MeasureSpec.makeMeasureSpec(maxBody, MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
            setMeasuredDimension(width, MeasureSpec.getSize(heightMeasureSpec));
        }

        @Override
        public boolean dispatchTouchEvent(MotionEvent ev) {
            // takes touches only on the toast itself
            if (ev.getActionMasked() == MotionEvent.ACTION_DOWN) {
                final float y = ev.getY() - body.getTranslationY();
                final float x = ev.getX();
                if (y < 0 || y > body.getHeight() || x < body.getLeft() || x > body.getRight()) {
                    return false;
                }
            }
            return super.dispatchTouchEvent(ev);
        }

        @Override
        public boolean onInterceptTouchEvent(MotionEvent ev) {
            return true;
        }

        @SuppressLint("ClickableViewAccessibility")
        @Override
        public boolean onTouchEvent(MotionEvent ev) {
            if (leaving) {
                return false;
            }
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    AndroidUtilities.cancelRunOnUIThread(timeout);
                    back.cancel();
                    downY = lastY = ev.getRawY();
                    tracking = true;
                    if (velocity == null) {
                        velocity = VelocityTracker.obtain();
                    } else {
                        velocity.clear();
                    }
                    velocity.addMovement(ev);
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (!tracking) {
                        return false;
                    }
                    velocity.addMovement(ev);
                    final float dy = ev.getRawY() - lastY;
                    lastY = ev.getRawY();
                    final float next = drag + dy;
                    // up follows the finger; down only gives a little
                    drag = next < 0 ? next : drag + dy * 0.25f;
                    apply();
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (!tracking) {
                        return false;
                    }
                    tracking = false;
                    float vy = 0;
                    if (velocity != null) {
                        velocity.addMovement(ev);
                        velocity.computeCurrentVelocity(1000);
                        vy = velocity.getYVelocity() / AndroidUtilities.density;
                    }
                    if (drag < -dp(24) || vy < -400) {
                        dismiss();
                    } else {
                        springFrom = drag;
                        back.setDuration(BACK_MS);
                        back.start();
                    }
                    return true;
            }
            return false;
        }

        @Override
        protected void onDetachedFromWindow() {
            super.onDetachedFromWindow();
            AndroidUtilities.cancelRunOnUIThread(timeout);
            shown.cancel();
            back.cancel();
            if (velocity != null) {
                velocity.recycle();
                velocity = null;
            }
            if (!leaving) {
                // the screen went away under it
                leaving = true;
                body.surface.releaseSnapshot();
                if (showing == this) {
                    showing = null;
                }
                AndroidUtilities.runOnUIThread(NeoToast::next);
            }
        }
    }

    @SuppressLint("ViewConstructor")
    private static final class Body extends LinearLayout {

        final LiquidumSurface surface = new LiquidumSurface();
        private final int[] location = new int[2];
        private final Path outlinePath = new Path();

        Body(Context context, Request request) {
            super(context);
            setOrientation(HORIZONTAL);
            setGravity(Gravity.CENTER_VERTICAL);
            setWillNotDraw(false);
            setMinimumHeight(dp(48));
            setClipToOutline(true);
            setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline outline) {
                    final int w = view.getWidth();
                    final int h = view.getHeight();
                    final float r = Math.min(w, h) * 0.5f;
                    LiquidumShape.applyOutline(outline, w, h, r, r, outlinePath);
                }
            });
            final boolean dark = Theme.isCurrentThemeDark();
            final int bgColor = Theme.getColor(Theme.key_dialogBackground);
            final int label = LiquidumVibrant.resolveLabelColor(LiquidumVibrant.luma(bgColor), dark, false);
            setPadding(dp(request.icon != 0 ? 16 : 20), dp(12), dp(20), dp(12));
            surface.setFallbackColor(Theme.multAlpha(bgColor, dark ? 0.80f : 0.92f));

            if (request.icon != 0) {
                final ImageView icon = new ImageView(context);
                final Drawable d = ContextCompat.getDrawable(context, request.icon);
                if (d != null) {
                    d.mutate().setColorFilter(new PorterDuffColorFilter(label, PorterDuff.Mode.SRC_IN));
                }
                icon.setImageDrawable(d);
                icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
                addView(icon, LayoutHelper.createLinear(18, 18, Gravity.CENTER_VERTICAL, 0, 0, 10, 0));
            }
            final TextView text = new TextView(context);
            text.setText(request.message);
            text.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
            text.setTypeface(AndroidUtilities.bold());
            text.setTextColor(label);
            text.setMaxLines(2);
            text.setEllipsize(TextUtils.TruncateAt.END);
            if (Build.VERSION.SDK_INT >= 28) {
                text.setLineHeight(dp(20));
            }
            addView(text, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_VERTICAL));
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            final float r = Math.min(w, h) * 0.5f;
            surface.setRadii(r, r);
            invalidateOutline();
        }

        @Override
        protected void onLayout(boolean changed, int l, int t, int r, int b) {
            super.onLayout(changed, l, t, r, b);
            final float radius = Math.min(r - l, b - t) * 0.5f;
            surface.setRadii(radius, radius);
            if (changed) {
                invalidateOutline();
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            getLocationOnScreen(location);
            surface.setSourceOffset(location[0], location[1]);
            surface.setBounds(0, 0, getWidth(), getHeight());
            surface.draw(canvas);
        }
    }
}
