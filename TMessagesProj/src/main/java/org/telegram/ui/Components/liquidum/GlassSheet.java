/*
 * Part of iGram's Liquidum port: NeoUI's GlassSheet (engine/glass_sheet.dart _SheetMetrics, sheets.dart
 * NeoSheetGrabber; adapted from Liquidum 1.1.0, MIT License, Copyright (c) 2026 Mohammed AL-Samarraie) as an Android
 * bottom sheet.
 */
package org.telegram.ui.Components.liquidum;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.ui.ActionBar.BottomSheet;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.LayoutHelper;

/**
 * A sheet of floating Liquidum glass: 8pt from the screen's sides and bottom, corners of 38pt, UIKit's grabber (a
 * 36 by 5pt capsule 5pt from the top), a title in 17pt semibold, a scrolling message in 15pt and actions as the
 * alert's 48pt capsules 8pt apart. It comes in and leaves on NeoUI's critically damped spring (BottomSheet's), a
 * swipe down sends it away. Its glass sees the screen under it, dimmed (LiquidumSurface: frosted below Android 13).
 */
public class GlassSheet extends BottomSheet {

    public static final float TOP_RADIUS = 38;
    public static final float INSET = 8;
    /** NeoUI's medium detent: the sheet's most height, as a part of the screen's. */
    public static final float MEDIUM = 0.56f;

    private final LiquidumSurface surface = new LiquidumSurface();
    private final Panel panel;
    private final LinearLayout column;
    private final LinearLayout actions;
    private TextView titleView;
    private TextView messageView;
    private ScrollView scroll;
    private final boolean dark;

    public GlassSheet(Context context, @Nullable Theme.ResourcesProvider resourcesProvider) {
        super(context, false, resourcesProvider);
        dark = AndroidUtilities.computePerceivedBrightness(getThemedColor(Theme.key_dialogBackground)) < 0.721f;
        setApplyTopPadding(false);
        setApplyBottomPadding(false);

        panel = new Panel(context);
        panel.setWillNotDraw(false);
        panel.setClipToPadding(false);
        panel.setClipChildren(false);

        column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        panel.addView(column, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.TOP, INSET, 0, INSET, INSET));

        actions = new LinearLayout(context);
        actions.setOrientation(LinearLayout.VERTICAL);
        actions.setPadding(dp(16), dp(16), dp(16), dp(16));
        surface.setRadii(dp(TOP_RADIUS), dp(TOP_RADIUS));
        surface.setFallbackColor(Theme.multAlpha(getThemedColor(Theme.key_dialogBackground), dark ? 0.80f : 0.92f));
        containerView = panel;
    }

    private int labelColor() {
        return dark ? 0xF2FFFFFF : 0xFF000000;
    }

    /** iGram: overrides BottomSheet.setTitle (void); the title is GlassSheet's own view, not BottomSheet's. */
    @Override
    public void setTitle(CharSequence title) {
        if (titleView == null) {
            titleView = new TextView(getContext());
            titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 17);
            titleView.setTypeface(AndroidUtilities.bold());
            titleView.setGravity(Gravity.CENTER);
            titleView.setTextColor(labelColor());
            if (Build.VERSION.SDK_INT >= 28) {
                titleView.setLineHeight(dp(22));
            }
            // under the grabber (5pt + 5pt), as UIKit's sheet title
            column.addView(titleView, 0, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 30, 22, 30, 0));
        }
        titleView.setText(title);
    }

    /** The sheet's text, in a scroll as tall as the medium detent leaves; it can be selected. */
    public GlassSheet setMessage(CharSequence message) {
        if (messageView == null) {
            scroll = new ScrollView(getContext()) {
                @Override
                protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                    final int max = (int) (AndroidUtilities.displaySize.y * MEDIUM) - dp(150);
                    super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(Math.max(dp(80), max), MeasureSpec.AT_MOST));
                }
            };
            scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
            scroll.setVerticalScrollBarEnabled(false);
            messageView = new TextView(getContext());
            messageView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
            messageView.setTextColor(labelColor());
            messageView.setLinkTextColor(dark ? 0xFF0A84FF : 0xFF007AFE);
            messageView.setTextIsSelectable(true);
            if (Build.VERSION.SDK_INT >= 28) {
                messageView.setLineHeight(dp(20));
            }
            scroll.addView(messageView, LayoutHelper.createScroll(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.TOP));
            column.addView(scroll, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 30, titleView != null ? 7 : 26, 30, 4));
        }
        messageView.setText(message);
        return this;
    }

    /** An action: the prominent one a blue capsule with a white semibold label, a destructive one in red. */
    public GlassSheet addAction(CharSequence label, boolean prominent, boolean destructive, @Nullable Runnable onClick) {
        if (actions.getParent() == null) {
            column.addView(actions, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        }
        final TextView button = new TextView(getContext());
        button.setText(label);
        button.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 17);
        button.setGravity(Gravity.CENTER);
        button.setSingleLine(true);
        button.setEllipsize(TextUtils.TruncateAt.END);
        button.setPadding(dp(12), 0, dp(12), 0);
        button.setTypeface(prominent ? AndroidUtilities.bold() : Typeface.DEFAULT);
        button.setTextColor(prominent ? 0xFFFFFFFF : destructive ? (dark ? 0xFFFF4245 : 0xFFFF383C) : (dark ? 0xFFFFFFFF : 0xFF000000));
        button.setBackground(capsule(prominent));
        button.setOnClickListener(v -> {
            dismiss();
            if (onClick != null) {
                onClick.run();
            }
        });
        actions.addView(button, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48, 0, actions.getChildCount() == 0 ? 0 : 8, 0, 0));
        return this;
    }

    /** NeoUI's capsule fills (GlassAlert's): black 0.12 / white 0.108, pressed at 0.4; the blue one 18% darker. */
    private StateListDrawable capsule(boolean prominent) {
        final int fill = prominent ? (dark ? 0xFF0A84FF : 0xFF007AFE) : (dark ? 0x1CFFFFFF : 0x1F000000);
        final int pressed = prominent ? ColorUtils.blendARGB(fill, 0xFF000000, 0.18f) : Theme.multAlpha(fill, 0.4f);
        final GradientDrawable normal = new GradientDrawable();
        normal.setCornerRadius(dp(24));
        normal.setColor(fill);
        final GradientDrawable down = new GradientDrawable();
        down.setCornerRadius(dp(24));
        down.setColor(pressed);
        final StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_pressed}, down);
        states.addState(new int[]{}, normal);
        states.setEnterFadeDuration(90);
        states.setExitFadeDuration(260);
        return states;
    }

    @Override
    public void show() {
        // the screen under the sheet, before its window comes
        LiquidumSurface.capture((bitmap, matrix) -> surface.setSnapshot(bitmap, matrix));
        surface.setDimColor(ColorUtils.setAlphaComponent(0xFF000000, dimBehind ? dimBehindAlpha : 0));
        super.show();
    }

    @Override
    protected boolean canDismissWithSwipe() {
        return true;
    }

    private final class Panel extends FrameLayout {

        private final int[] location = new int[2];
        private final Paint grabberPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF grabber = new RectF();

        Panel(Context context) {
            super(context);
            // UIKit's grabber: 0x66EBEBF5 dark, 0x4D3C3C43 light
            grabberPaint.setColor(dark ? 0x66EBEBF5 : 0x4D3C3C43);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            getLocationOnScreen(location);
            final int inset = dp(INSET);
            surface.setSourceOffset(location[0], location[1]);
            surface.setBounds(inset, 0, getWidth() - inset, getHeight() - inset);
            surface.draw(canvas);
            final float cx = getWidth() / 2f;
            grabber.set(cx - dp(18), dp(5), cx + dp(18), dp(10));
            canvas.drawRoundRect(grabber, dp(2.5f), dp(2.5f), grabberPaint);
        }

        @Override
        protected void onDetachedFromWindow() {
            super.onDetachedFromWindow();
            surface.releaseSnapshot();
        }
    }
}
