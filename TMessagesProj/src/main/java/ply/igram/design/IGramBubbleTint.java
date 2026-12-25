/*
 * iGram — incoming & outgoing bubbles tinted from the chat's wallpaper, as Telegram iOS does. GPL-3.0 (see LICENSE).
 *
 * The open chat's wallpaper gives:
 *  - One mean color (for incoming bubble hue tinting, keeping light mode crisp white as Telegram iOS does).
 *  - Four harmonized vivid gradient stops (for outgoing Wallpaper Bubbles, Item 18), updated whenever the
 *    active chat wallpaper changes or is viewed.
 * All color math runs once per wallpaper change (never per frame) and caches results for plain and selected states.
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

import uz.unnarsx.cherrygram.core.configs.CherrygramAppearanceConfig;

public final class IGramBubbleTint {

    private IGramBubbleTint() {
    }

    private static final float AMOUNT = 0.85f;

    /** The wallpaper's mean color, 0: none (the theme's bubble as it is). */
    private static volatile int wallpaperColor;

    /** Cached 4-stop vivid gradient extracted from the active wallpaper for outgoing bubbles. */
    private static volatile int[] outgoingGradientNormal;
    private static volatile int[] outgoingGradientSelected;
    private static volatile Drawable lastWallpaperRef;

    public static boolean isEnabled() {
        return true;
    }

    /** Whether Wallpaper Bubbles (outgoing multi-color gradient) is enabled in Appearance preferences. */
    public static boolean isWallpaperBubblesEnabled() {
        return CherrygramAppearanceConfig.INSTANCE.getWallpaperBubbles();
    }

    /** Whether a live wallpaper gradient is available for outgoing bubbles. */
    public static boolean hasWallpaperGradient() {
        ensureWallpaperLoaded();
        return outgoingGradientNormal != null;
    }

    /** Clears cached gradient & mean color so the next draw re-extracts from the active wallpaper. */
    public static void clearCache() {
        wallpaperColor = 0;
        outgoingGradientNormal = null;
        outgoingGradientSelected = null;
        lastWallpaperRef = null;
        synchronized (HSL) {
            cacheWall[0] = 0;
            cacheWall[1] = 0;
        }
    }

    /** Lazy fallback when a chat opens before setWallpaper() was called with the active wallpaper. */
    private static void ensureWallpaperLoaded() {
        if (outgoingGradientNormal != null) {
            return;
        }
        try {
            final Drawable cached = Theme.getCachedWallpaperNonBlocking();
            if (cached != null && cached != lastWallpaperRef) {
                setWallpaper(cached);
            }
        } catch (Throwable e) {
            FileLog.e(e);
        }
    }

    /** The open chat's wallpaper changed. */
    public static void setWallpaper(Drawable drawable) {
        lastWallpaperRef = drawable;
        final int color = meanColor(drawable);
        wallpaperColor = color;
        final int[] rawStops = extractStops(drawable, color);
        if (rawStops != null && rawStops.length >= 2) {
            outgoingGradientNormal = buildVividGradient(rawStops, false);
            outgoingGradientSelected = buildVividGradient(rawStops, true);
        } else {
            outgoingGradientNormal = null;
            outgoingGradientSelected = null;
        }
    }

    /** Returns the 4-color vivid gradient for outgoing bubbles ([color, grad1, grad2, grad3]), or null. */
    public static int[] getOutgoingGradient(boolean selected) {
        if (!isWallpaperBubblesEnabled()) {
            return null;
        }
        ensureWallpaperLoaded();
        return selected ? outgoingGradientSelected : outgoingGradientNormal;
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

    private static int[] extractStops(Drawable drawable, int fallbackMean) {
        try {
            if (drawable == null) {
                return null;
            }
            if (drawable instanceof ChatBackgroundDrawable) {
                return extractStops(((ChatBackgroundDrawable) drawable).getDrawable(true), fallbackMean);
            }
            if (drawable instanceof org.telegram.utils.wallpaper.drawable.MotionBackgroundDrawable) {
                final int[] colors = ((org.telegram.utils.wallpaper.drawable.MotionBackgroundDrawable) drawable).getColors();
                return normalizeToFour(colors, fallbackMean);
            }
            if (drawable instanceof BackgroundGradientDrawable) {
                final int[] colors = ((BackgroundGradientDrawable) drawable).getColorsList();
                return normalizeToFour(colors, fallbackMean);
            }
            if (drawable instanceof BitmapDrawable) {
                final Bitmap bitmap = ((BitmapDrawable) drawable).getBitmap();
                if (bitmap != null && !bitmap.isRecycled()) {
                    return sampleQuadrants(bitmap, fallbackMean);
                }
            }
            if (drawable instanceof ColorDrawable) {
                final int c = ((ColorDrawable) drawable).getColor() | 0xFF000000;
                return makeAnalogousStops(c);
            }
        } catch (Throwable e) {
            FileLog.e(e);
        }
        return fallbackMean != 0 ? makeAnalogousStops(fallbackMean) : null;
    }

    private static int[] normalizeToFour(int[] colors, int fallbackMean) {
        if (colors == null || colors.length == 0) {
            return fallbackMean != 0 ? makeAnalogousStops(fallbackMean) : null;
        }
        int valid = 0;
        for (int c : colors) {
            if (c != 0) valid++;
        }
        if (valid == 0) {
            return fallbackMean != 0 ? makeAnalogousStops(fallbackMean) : null;
        }
        int[] out = new int[4];
        int idx = 0;
        for (int c : colors) {
            if (c != 0 && idx < 4) {
                out[idx++] = c | 0xFF000000;
            }
        }
        if (idx == 1) {
            return makeAnalogousStops(out[0]);
        }
        while (idx < 4) {
            out[idx] = out[idx - 1];
            idx++;
        }
        return out;
    }

    private static int[] sampleQuadrants(Bitmap bitmap, int fallbackMean) {
        final int w = bitmap.getWidth();
        final int h = bitmap.getHeight();
        if (w < 4 || h < 4) {
            return fallbackMean != 0 ? makeAnalogousStops(fallbackMean) : null;
        }
        final int[][] bounds = new int[][] {
                { 0, 0, w / 2, h / 2 },
                { w / 2, 0, w, h / 2 },
                { 0, h / 2, w / 2, h },
                { w / 2, h / 2, w, h }
        };
        final int[] result = new int[4];
        for (int q = 0; q < 4; q++) {
            final int x0 = bounds[q][0], y0 = bounds[q][1];
            final int x1 = bounds[q][2], y1 = bounds[q][3];
            final int stepX = Math.max(1, (x1 - x0) / 6);
            final int stepY = Math.max(1, (y1 - y0) / 6);
            long r = 0, g = 0, b = 0;
            int n = 0;
            for (int y = y0; y < y1; y += stepY) {
                for (int x = x0; x < x1; x += stepX) {
                    final int px = bitmap.getPixel(x, y);
                    r += Color.red(px);
                    g += Color.green(px);
                    b += Color.blue(px);
                    n++;
                }
            }
            result[q] = n > 0 ? Color.rgb((int) (r / n), (int) (g / n), (int) (b / n)) : (fallbackMean != 0 ? fallbackMean : 0xFF0A84FF);
        }
        return result;
    }

    private static int[] makeAnalogousStops(int seed) {
        final float[] hsl = new float[3];
        ColorUtils.colorToHSL(seed | 0xFF000000, hsl);
        final float baseH = hsl[0];
        final float baseS = hsl[1] < 0.12f ? 0.58f : Math.max(0.55f, Math.min(hsl[1], 0.85f));
        final float[] shifts = new float[] { 0f, 18f, -16f, 34f };
        final int[] out = new int[4];
        for (int i = 0; i < 4; i++) {
            hsl[0] = (baseH + shifts[i] + 360f) % 360f;
            hsl[1] = baseS;
            hsl[2] = 0.44f + (i * 0.03f);
            out[i] = ColorUtils.HSLToColor(hsl) | 0xFF000000;
        }
        return out;
    }

    private static int[] buildVividGradient(int[] rawStops, boolean selected) {
        final int[] out = new int[4];
        final float[] hsl = new float[3];
        final float[] targetL = selected
                ? new float[] { 0.34f, 0.38f, 0.42f, 0.45f }
                : new float[] { 0.40f, 0.45f, 0.49f, 0.53f };
        for (int i = 0; i < 4; i++) {
            final int c = rawStops[i % rawStops.length] | 0xFF000000;
            ColorUtils.colorToHSL(c, hsl);
            // Boost neutral/muted wallpapers slightly so outgoing bubbles stay vivid yet readable under white text
            if (hsl[1] < 0.15f) {
                hsl[0] = (212f + i * 14f) % 360f; // crisp iOS blue-violet fallback for monochrome wallpapers
                hsl[1] = 0.72f;
            } else {
                hsl[1] = Math.max(0.58f, Math.min(0.88f, hsl[1] * 1.18f));
            }
            hsl[2] = targetL[i];
            out[i] = ColorUtils.HSLToColor(hsl) | 0xFF000000;
        }
        return out;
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
