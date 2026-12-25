/*
 * Part of iGram's Liquidum port: the metrics of NeoUI's GlassMenu / GlassContextMenu (engine/glass_menu.dart,
 * _MenuMetrics, iOS 26.5; adapted from Liquidum 1.1.0, MIT License, Copyright (c) 2026 Mohammed AL-Samarraie) on
 * Telegram's popup menus.
 */
package org.telegram.ui.Components.liquidum;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.util.TypedValue;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;

import org.telegram.messenger.LocaleController;

import org.telegram.ui.ActionBar.ActionBarMenuSubItem;
import org.telegram.ui.ActionBar.ActionBarPopupWindow;

/**
 * UIKit's menu on a Telegram popup: a 250pt platter of large regular glass with continuous corners of 34pt, rows
 * 42pt tall and 10pt from the top and bottom, labels in 17pt. The rows' ripples follow the platter's corners. Applied
 * once, after the menu's rows are added.
 */
public final class GlassMenuStyle {

    public static final int WIDTH = 250;
    public static final int RADIUS = 34;
    public static final int ROW = 42;
    public static final int PAD = 10;
    public static final float LABEL = 17;
    public static final int GROUP_GAP = 21;
    public static final int DIVIDER_INSET = 24;
    public static final int CHECK_WIDTH = 21;
    public static final float ICON_CENTER = 55.17f;
    public static final int LABEL_WITH_ICONS = 79;
    public static final int LABEL_PAD = 28;
    public static final int CHEVRON_X = 214;
    public static final int PLAIN_ICON_CENTER = 40;
    public static final int PLAIN_LABEL_WITH_ICONS = 64;
    public static final int HEADER_HEIGHT = 62;

    private GlassMenuStyle() {
    }

    public static void applyContextMenu(ActionBarPopupWindow.ActionBarPopupWindowLayout layout) {
        if (layout == null) {
            return;
        }
        layout.setMinimumWidth(dp(WIDTH));
        boolean hasIcons = false;
        ActionBarMenuSubItem first = null, last = null;
        for (int i = 0, n = layout.getItemsCount(); i < n; i++) {
            final View child = layout.getItemAt(i);
            if (child == null || child.getVisibility() == View.GONE) {
                continue;
            }
            if (child instanceof ActionBarMenuSubItem) {
                final ActionBarMenuSubItem item = (ActionBarMenuSubItem) child;
                item.setItemHeight(ROW);
                if (item.getTextView() != null) {
                    item.getTextView().setTextSize(TypedValue.COMPLEX_UNIT_DIP, LABEL);
                }
                if (item.imageView != null && item.imageView.getVisibility() == View.VISIBLE && item.imageView.getDrawable() != null) {
                    hasIcons = true;
                }
                if (first == null) {
                    first = item;
                }
                last = item;
            }
        }
        if (hasIcons) {
            final int slotPad = dp(43);
            for (int i = 0, n = layout.getItemsCount(); i < n; i++) {
                final View child = layout.getItemAt(i);
                if (child instanceof ActionBarMenuSubItem) {
                    final ActionBarMenuSubItem item = (ActionBarMenuSubItem) child;
                    if (item.getTextView() != null && (item.imageView == null || item.imageView.getVisibility() != View.VISIBLE || item.imageView.getDrawable() == null)) {
                        final int left = LocaleController.isRTL ? item.getTextView().getPaddingLeft() : Math.max(item.getTextView().getPaddingLeft(), slotPad);
                        final int right = LocaleController.isRTL ? Math.max(item.getTextView().getPaddingRight(), slotPad) : item.getTextView().getPaddingRight();
                        item.getTextView().setPadding(left, item.getTextView().getPaddingTop(), right, item.getTextView().getPaddingBottom());
                    }
                }
            }
        }
        for (int i = 0, n = layout.getItemsCount(); i < n; i++) {
            final View child = layout.getItemAt(i);
            if (child instanceof ActionBarMenuSubItem) {
                ((ActionBarMenuSubItem) child).updateSelectorBackground(child == first && child == layout.getItemAt(firstVisible(layout)), child == last, RADIUS);
            } else if (child != null && child.getLayoutParams() instanceof android.view.ViewGroup.MarginLayoutParams) {
                final android.view.ViewGroup.MarginLayoutParams lp = (android.view.ViewGroup.MarginLayoutParams) child.getLayoutParams();
                if (lp.height > 0 && lp.height <= dp(2)) {
                    lp.leftMargin = dp(DIVIDER_INSET);
                    lp.rightMargin = dp(DIVIDER_INSET);
                    child.setLayoutParams(lp);
                }
            }
        }
        layout.setEdgeRowsInset(dp(PAD));
        attachDragToSelect(layout);
    }

    private static void attachDragToSelect(ActionBarPopupWindow.ActionBarPopupWindowLayout layout) {
        final ActionBarMenuSubItem[] active = new ActionBarMenuSubItem[1];
        final int[] loc = new int[2];
        final View.OnTouchListener listener = (v, event) -> {
            final int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                active[0] = (v instanceof ActionBarMenuSubItem) ? (ActionBarMenuSubItem) v : null;
                return false;
            }
            if (action == MotionEvent.ACTION_MOVE) {
                final float rawX = event.getRawX();
                final float rawY = event.getRawY();
                ActionBarMenuSubItem hit = null;
                for (int i = 0, n = layout.getItemsCount(); i < n; i++) {
                    final View child = layout.getItemAt(i);
                    if (!(child instanceof ActionBarMenuSubItem) || child.getVisibility() != View.VISIBLE || !child.isEnabled()) {
                        continue;
                    }
                    child.getLocationOnScreen(loc);
                    if (rawX >= loc[0] && rawX <= loc[0] + child.getWidth() && rawY >= loc[1] && rawY <= loc[1] + child.getHeight()) {
                        hit = (ActionBarMenuSubItem) child;
                        break;
                    }
                }
                if (hit != active[0]) {
                    if (active[0] != null) {
                        active[0].setPressed(false);
                    }
                    active[0] = hit;
                    if (hit != null) {
                        hit.getLocationOnScreen(loc);
                        hit.drawableHotspotChanged(rawX - loc[0], rawY - loc[1]);
                        hit.setPressed(true);
                        hit.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                    }
                }
                return hit != null && hit != v;
            }
            if (action == MotionEvent.ACTION_UP) {
                final ActionBarMenuSubItem target = active[0];
                active[0] = null;
                if (target != null && target != v) {
                    target.setPressed(false);
                    target.performClick();
                    return true;
                }
                return false;
            }
            if (action == MotionEvent.ACTION_CANCEL) {
                if (active[0] != null) {
                    active[0].setPressed(false);
                    active[0] = null;
                }
                return false;
            }
            return false;
        };
        for (int i = 0, n = layout.getItemsCount(); i < n; i++) {
            final View child = layout.getItemAt(i);
            if (child instanceof ActionBarMenuSubItem && child.isClickable()) {
                child.setOnTouchListener(listener);
            }
        }
    }

    private static int firstVisible(ActionBarPopupWindow.ActionBarPopupWindowLayout layout) {
        for (int i = 0, n = layout.getItemsCount(); i < n; i++) {
            final View child = layout.getItemAt(i);
            if (child != null && child.getVisibility() != View.GONE) {
                return i;
            }
        }
        return 0;
    }
}
