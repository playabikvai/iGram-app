/*
 * iGram — incoming bubbles tinted from the chat's wallpaper, as Telegram iOS does. GPL-3.0 (see LICENSE).
 *
 * The open chat's wallpaper gives one mean color (a gradient's colors averaged, a picture's mean pixel, a plain
 * color as it is). Its hue, at a low saturation, colors the incoming bubble: in the dark a deep tone of it, in the
 * light a near-white one, over the theme's own bubble at 85%. A gray wallpaper leaves the theme's bubble as it is.
 * The tint is computed once per wallpaper (never on a frame) and cached for the bubble colors it was asked for.
 */
package ply.igram.design;

import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;

import androidx.core.graphics.ColorUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.FileLog;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.ChatBackgroundDrawable;
import org.telegram.ui.Components.BackgroundGradientDrawable;

public final class IGramBubbleTint {

    private IGramBubbleTint() {
    }

    private static final float AMOUNT = 0.85f;

    /** The wallpaper's mean color, 0: none (the theme's bubble as it is). */
    private static volatile int wallpaperColor;

    public static boolean isEnabled() {
        return true;
    }

    /** The open chat's wallpaper changed. */
    public static void setWallpaper(Drawable drawable) {
        final int color = meanColor(drawable);
        wallpaperColor = color;
    }

    private static final float[] HSL = new float[3];
    // one cached result for the plain bubble and one for the selected: both are asked for on the same frames
    private static final int[] cacheWall = new int[2], cacheBase = new int[2], cacheResult = new int[2];
    private static final boolean[] cacheDark = new boolean[2];

    /** The incoming bubble's color over this wallpaper, from the theme's {@code base}. */
    public static int tint(int base, boolean selected) {
        final int wall = wallpaperColor;
        if (wall == 0 || !isEnabled()) {
            return base;
        }
        // dark/light from the bubble itself, so a chat theme that differs from the app theme stays readable
        final boolean dark = ColorUtils.calculateLuminance(base | 0xFF000000) < 0.5;
        final int slot = selected ? 1 : 0;
        synchronized (HSL) {
            if (cacheWall[slot] == wall && cacheBase[slot] == base && cacheDark[slot] == dark) {
                return cacheResult[slot];
            }
            ColorUtils.colorToHSL(wall | 0xFF000000, HSL);
            int result;
            if (!dark && !selected) {
                // Telegram iOS: the incoming bubble in the light is plain white, flat (no shadow)
                result = 0x00FFFFFF | (base & 0xFF000000);
            } else if (HSL[1] < 0.08f) {
                result = base;
            } else {
                final float s = Math.min(HSL[1], 0.6f);
                if (dark) {
                    HSL[1] = s * 0.45f;
                    HSL[2] = selected ? 0.26f : 0.2f;
                } else {
                    HSL[1] = s * 0.5f;
                    HSL[2] = selected ? 0.9f : 0.96f;
                }
                result = ColorUtils.blendARGB(base | 0xFF000000, ColorUtils.HSLToColor(HSL), AMOUNT);
                result = (result & 0x00FFFFFF) | (base & 0xFF000000);
            }
            cacheWall[slot] = wall;
            cacheBase[slot] = base;
            cacheDark[slot] = dark;
            cacheResult[slot] = result;
            return result;
        }
    }

    private static int meanColor(Drawable drawable) {
        try {
            if (drawable == null) {
                return 0;
            }
            if (drawable instanceof ChatBackgroundDrawable) {
                return meanColor(((ChatBackgroundDrawable) drawable).getDrawable(true));
            }
            if (drawable instanceof org.telegram.utils.wallpaper.drawable.MotionBackgroundDrawable) {
                return mean(((org.telegram.utils.wallpaper.drawable.MotionBackgroundDrawable) drawable).getColors());
            }
            if (drawable instanceof BackgroundGradientDrawable) {
                return mean(((BackgroundGradientDrawable) drawable).getColorsList());
            }
            if (drawable instanceof ColorDrawable) {
                return ((ColorDrawable) drawable).getColor() | 0xFF000000;
            }
            if (drawable instanceof BitmapDrawable) {
                final Bitmap bitmap = ((BitmapDrawable) drawable).getBitmap();
                if (bitmap != null && !bitmap.isRecycled()) {
                    final int c = AndroidUtilities.calcBitmapColor(bitmap);
                    return c == 0 ? 0 : c | 0xFF000000;
                }
            }
        } catch (Throwable e) {
            FileLog.e(e);
        }
        return 0;
    }

    private static int mean(int[] colors) {
        if (colors == null || colors.length == 0) {
            return 0;
        }
        int r = 0, g = 0, b = 0, n = 0;
        for (int c : colors) {
            if (c == 0) {
                continue;
            }
            r += Color.red(c);
            g += Color.green(c);
            b += Color.blue(c);
            n++;
        }
        return n == 0 ? 0 : Color.rgb(r / n, g / n, b / n);
    }
}
