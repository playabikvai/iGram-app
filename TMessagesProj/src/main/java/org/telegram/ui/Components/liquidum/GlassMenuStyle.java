/*
 * Part of iGram's Liquidum port: the metrics of NeoUI's GlassMenu / GlassContextMenu (engine/glass_menu.dart,
 * _MenuMetrics, iOS 26.5; adapted from Liquidum 1.1.0, MIT License, Copyright (c) 2026 Mohammed AL-Samarraie) on
 * Telegram's popup menus.
 */
package org.telegram.ui.Components.liquidum;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.util.TypedValue;
import android.view.View;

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

    private GlassMenuStyle() {
    }

    public static void applyContextMenu(ActionBarPopupWindow.ActionBarPopupWindowLayout layout) {
        if (layout == null) {
            return;
        }
        layout.setMinimumWidth(dp(WIDTH));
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
                if (first == null) {
                    first = item;
                }
                last = item;
            }
        }
        for (int i = 0, n = layout.getItemsCount(); i < n; i++) {
            final View child = layout.getItemAt(i);
            if (child instanceof ActionBarMenuSubItem) {
                ((ActionBarMenuSubItem) child).updateSelectorBackground(child == first && child == layout.getItemAt(firstVisible(layout)), child == last, RADIUS);
            }
        }
        layout.setEdgeRowsInset(dp(PAD));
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
