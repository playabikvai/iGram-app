/*
 * iGram — Telegram-iOS design for Android. GPL-3.0 (see LICENSE).
 *
 * iOS uses SF Pro, which may not be redistributed. iGram bundles Inter (SIL Open Font License 1.1,
 * https://rsms.me/inter, assets/fonts/inter_OFL.txt), the closest open SF-like grotesque.
 * Glyphs Inter lacks (Persian/Arabic, CJK, emoji) fall back to the system fonts as before.
 */
package ply.igram.design;

import android.graphics.Typeface;

import org.telegram.messenger.ApplicationLoader;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

public final class IGramFonts {

    public static final String REGULAR = "fonts/inter_regular.ttf";
    public static final String ITALIC = "fonts/inter_italic.ttf";
    public static final String MEDIUM = "fonts/inter_medium.ttf";
    public static final String SEMIBOLD = "fonts/inter_semibold.ttf";
    public static final String SEMIBOLD_ITALIC = "fonts/inter_semibolditalic.ttf";
    public static final String BOLD = "fonts/inter_bold.ttf";
    public static final String EXTRABOLD = "fonts/inter_extrabold.ttf";

    private static boolean installed;

    private IGramFonts() {
    }

    private static Boolean enabledCache;

    /**
     * Inter is off by default: the app uses Telegram's normal system font. Builds before this one defaulted
     * to Inter, so a one-time migration resets the stored value to off. The Inter path stays available
     * (mainconfig "igram_inter_font" = true) but nothing in the UI turns it on.
     */
    public static boolean isEnabled() {
        if (enabledCache != null) {
            return enabledCache;
        }
        boolean value = false;
        try {
            if (ApplicationLoader.applicationContext == null) {
                return false;
            }
            final android.content.SharedPreferences p = ApplicationLoader.applicationContext.getSharedPreferences("mainconfig", 0);
            if (!p.getBoolean("igram_inter_font_reset_v2", false)) {
                p.edit().putBoolean("igram_inter_font", false).putBoolean("igram_inter_font_reset_v2", true).commit();
            }
            value = p.getBoolean("igram_inter_font", false);
        } catch (Throwable ignore) {
            value = false;
        }
        enabledCache = value;
        return value;
    }

    /** The Inter file that replaces one of Telegram's Roboto assets, or null to keep it. */
    public static String mapAsset(String assetPath) {
        if (assetPath == null || !isEnabled()) {
            return null;
        }
        switch (assetPath) {
            case "fonts/rregular.ttf":
                return REGULAR;
            case "fonts/ritalic.ttf":
                return ITALIC;
            case "fonts/rmedium.ttf":
                return SEMIBOLD; // iOS titles and names are semibold
            case "fonts/rmediumitalic.ttf":
                return SEMIBOLD_ITALIC;
            case "fonts/rextrabold.ttf":
                return EXTRABOLD;
        }
        return null;
    }

    private static final java.util.HashMap<String, Typeface> cache = new java.util.HashMap<>();

    /** Loads an Inter face once per process (shared by the default-font install and AndroidUtilities.getTypeface). */
    public static Typeface load(String assetPath) {
        synchronized (cache) {
            Typeface t = cache.get(assetPath);
            if (t == null) {
                t = Typeface.createFromAsset(ApplicationLoader.applicationContext.getAssets(), assetPath);
                cache.put(assetPath, t);
            }
            return t;
        }
    }

    /**
     * Makes Inter the default sans-serif of the process, so every Paint and TextView without an explicit
     * typeface draws with it. Done once, before any UI; every step is optional and falls back silently.
     */
    public static void installAsDefault() {
        if (installed || !isEnabled()) {
            return;
        }
        installed = true;
        final Typeface regular;
        final Typeface bold;
        try {
            regular = load(REGULAR);
            bold = load(BOLD);
        } catch (Throwable e) {
            return;
        }
        if (regular == null || bold == null || regular == Typeface.DEFAULT) {
            return; // asset missing or unreadable: keep the system font everywhere
        }
        setStatic("DEFAULT", regular);
        setStatic("SANS_SERIF", regular);
        setStatic("DEFAULT_BOLD", bold);
        try {
            final Field defaults = Typeface.class.getDeclaredField("sDefaults");
            defaults.setAccessible(true);
            final Object value = defaults.get(null);
            if (value instanceof Typeface[]) {
                final Typeface[] arr = (Typeface[]) value;
                if (arr.length >= 2) {
                    arr[Typeface.NORMAL] = regular;
                    arr[Typeface.BOLD] = bold;
                }
            }
        } catch (Throwable ignore) {
        }
        try {
            final Method setDefault = Typeface.class.getDeclaredMethod("setDefault", Typeface.class);
            setDefault.setAccessible(true);
            setDefault.invoke(null, regular);
        } catch (Throwable ignore) {
        }
        // The system font map ("sans-serif" family lookups) is deliberately left alone: changing it would reach
        // every explicit family request in the process. Text without a typeface already follows the default.
    }

    private static void setStatic(String name, Typeface typeface) {
        try {
            final Field field = Typeface.class.getDeclaredField(name);
            field.setAccessible(true);
            field.set(null, typeface);
        } catch (Throwable ignore) {
        }
    }
}
