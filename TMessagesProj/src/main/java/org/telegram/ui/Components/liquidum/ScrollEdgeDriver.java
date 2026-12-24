/*
 * Part of iGram's Liquidum port: NeoUI's NeoScrollEdgeEffect widget (lib/src/scroll_edge.dart, adapted from
 * Liquidum 1.1.0, MIT License, Copyright (c) 2026 Mohammed AL-Samarraie) driving NeoScrollEdgeEffect.
 */
package org.telegram.ui.Components.liquidum;

import android.view.View;

import androidx.annotation.RequiresApi;

/**
 * The soft top edge of a scrolling view under a transparent bar (Android 13+), as NeoUI's NeoScrollEdgeEffect: it
 * shows over 250ms (ease in-out) once the content is scrolled and hides as it comes back to the top; the soft look
 * (no black; wash 0.8 light, 0.6 dark toward the page's background), the blur fading with it. The edge line is in the
 * view's own pixels. No allocation per frame: the effect is remade only when one of its inputs changes.
 */
@RequiresApi(api = 33)
public final class ScrollEdgeDriver {

    private static final float SHOW_SECONDS = 0.25f;
    private static final float WASH_LIGHT = 0.8f;
    private static final float WASH_DARK = 0.6f;

    private final NeoScrollEdgeEffect effect = new NeoScrollEdgeEffect();
    private float shown;
    private long lastNs;
    private boolean applied;

    /**
     * Applies the edge to view for this frame; true while it is still showing or hiding (the caller draws again).
     */
    public boolean apply(View view, float edgeY, boolean scrolled, boolean dark, int washColor) {
        final long now = System.nanoTime();
        final float dt = lastNs == 0 ? 0f : Math.min(0.1f, (now - lastNs) / 1e9f);
        final float target = scrolled ? 1f : 0f;
        if (shown != target) {
            final float step = dt / SHOW_SECONDS;
            shown = scrolled ? Math.min(1f, shown + step) : Math.max(0f, shown - step);
            lastNs = shown == target ? 0 : now;
        } else {
            lastNs = 0;
        }
        final float t = easeInOut(shown);
        if (t <= 0.001f) {
            if (applied) {
                effect.clear(view);
                applied = false;
            }
        } else {
            // whole pixels: a fraction of a pixel would remake the effect on every frame of a slow scroll
            effect.apply(view, Math.round(edgeY), true, t, 0f, (dark ? WASH_DARK : WASH_LIGHT) * t, washColor);
            applied = true;
        }
        return shown != target;
    }

    /** Takes the edge off the view at once (the bar became opaque, the screen changed mode). */
    public void clear(View view) {
        shown = 0;
        lastNs = 0;
        if (applied) {
            effect.clear(view);
            applied = false;
        }
    }

    private static float easeInOut(float x) {
        // Curves.easeInOut: cubic(0.42, 0, 0.58, 1)
        if (x <= 0f) {
            return 0f;
        }
        if (x >= 1f) {
            return 1f;
        }
        float lo = 0f, hi = 1f, s = x;
        for (int i = 0; i < 12; i++) {
            s = (lo + hi) / 2f;
            final float bx = bezier(s, 0.42f, 0.58f);
            if (bx < x) {
                lo = s;
            } else {
                hi = s;
            }
        }
        return bezier(s, 0f, 1f);
    }

    private static float bezier(float t, float p1, float p2) {
        final float u = 1f - t;
        return 3f * u * u * t * p1 + 3f * u * t * t * p2 + t * t * t;
    }
}
