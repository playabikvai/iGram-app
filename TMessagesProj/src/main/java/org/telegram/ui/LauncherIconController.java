package org.telegram.ui;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;

import androidx.core.content.pm.ShortcutManagerCompat;

import java.util.Calendar;

import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.MediaDataController;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.ui.ActionBar.Theme;

import uz.unnarsx.cherrygram.core.CherrygramLogger;
import uz.unnarsx.cherrygram.core.configs.CherrygramAppearanceConfig;

public class LauncherIconController {
    // iGram: launcher aliases Cherrygram had and iGram dropped (kept in the manifest, disabled, default icon)
    private static final String[] IG_LEGACY_ALIASES = {
            "CG_Icon_Aqua", "CG_Icon_Dark_Bra", "CG_Icon_Dark_NY", "CG_Icon_Palms", "CG_Icon_Palms_Bra", "CG_Icon_Turbo",
            "CG_Icon_Violet_Sunset_Bra", "CG_Icon_White_Cherry_Bra", "NoxIcon", "PremiumIcon", "TurboIcon"
    };

    public static void tryFixLauncherIconIfNeeded() {
        boolean igLegacyWasOn = false;
        try {
            final Context ctx = ApplicationLoader.applicationContext;
            final PackageManager pm = ctx.getPackageManager();
            for (String name : IG_LEGACY_ALIASES) {
                final android.content.ComponentName cn = new android.content.ComponentName(ctx.getPackageName(), "uz.unnarsx.cherrygram." + name);
                if (pm.getComponentEnabledSetting(cn) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED) {
                    igLegacyWasOn = true;
                    pm.setComponentEnabledSetting(cn, PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP);
                }
            }
        } catch (Exception ignore) {
        }
        if (igLegacyWasOn) {
            setIcon(LauncherIcon.CHERRY);
            return;
        }
        for (LauncherIcon icon : LauncherIcon.values()) {
            if (isEnabled(icon)) {
                return;
            }
        }

        setIcon(LauncherIcon.CHERRY);
    }

    public static boolean isEnabled(LauncherIcon icon) {
        Context ctx = ApplicationLoader.applicationContext;
        int i = ctx.getPackageManager().getComponentEnabledSetting(icon.getComponentName(ctx));
        return i == PackageManager.COMPONENT_ENABLED_STATE_ENABLED || i == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT && icon == LauncherIcon.CHERRY;
    }

    public static void setIcon(LauncherIcon icon) {
        Context ctx = ApplicationLoader.applicationContext;
        PackageManager pm = ctx.getPackageManager();
        for (LauncherIcon i : LauncherIcon.values()) {
            pm.setComponentEnabledSetting(i.getComponentName(ctx), i == icon ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED :
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP);
        }
        applySplashTheme(LaunchActivity.instance, icon);

        ShortcutManagerCompat.removeAllDynamicShortcuts(ctx);
        MediaDataController.getInstance(UserConfig.selectedAccount).buildShortcuts();
    }

    public enum LauncherIcon {
        /* iGram launcher icons: default = user's final icon, the rest are the user's alternate icons (full-bleed backgrounds). */
        CHERRY("CG_Icon_Cherry", R.drawable.ig_icon_bg_default, R.drawable.ig_icon_fg_default, R.string.IG_AppIcon_Default, 0, 0),
        LAVENDER("CG_Icon_Lavanda", R.drawable.ig_icon_bg_lavender, R.drawable.ig_icon_fg_none, R.string.IG_AppIcon_Lavender, 0, 0),
        SUNRISE("CG_Icon_Sunrise", R.drawable.ig_icon_bg_sunrise, R.drawable.ig_icon_fg_none, R.string.IG_AppIcon_Sunrise, 0, 0),
        SUNSET("CG_Icon_Sunset", R.drawable.ig_icon_bg_sunset, R.drawable.ig_icon_fg_none, R.string.IG_AppIcon_Sunset, 0, 0),
        VIOLET("CG_Icon_Violet_Sunset", R.drawable.ig_icon_bg_violet, R.drawable.ig_icon_fg_none, R.string.IG_AppIcon_Violet, 0, 0),
        LAGOON("CG_Icon_Laguna", R.drawable.ig_icon_bg_lagoon, R.drawable.ig_icon_fg_none, R.string.IG_AppIcon_Lagoon, 0, 0),
        NIGHT("CG_Icon_Night", R.drawable.ig_icon_bg_night, R.drawable.ig_icon_fg_none, R.string.IG_AppIcon_Night, 0, 0),
        YALDA("IG_Icon_Yalda", R.drawable.ig_icon_bg_yalda, R.drawable.ig_icon_fg_none, R.string.IG_AppIcon_Yalda, 0, 0),
        WINTER("CG_Icon_Cherry_NY", R.drawable.ig_icon_bg_winter, R.drawable.ig_icon_fg_none, R.string.IG_AppIcon_Winter, 0, 0),
        PEARL("CG_Icon_White_Cherry", R.drawable.ig_icon_bg_pearl, R.drawable.ig_icon_fg_none, R.string.IG_AppIcon_Pearl, 0, 0),
        ROSE_GOLD("IG_Icon_RoseGold", R.drawable.ig_icon_bg_rosegold, R.drawable.ig_icon_fg_none, R.string.IG_AppIcon_RoseGold, 0, 0),
        PERSIAN_RUG("IG_Icon_Rug", R.drawable.ig_icon_bg_rug, R.drawable.ig_icon_fg_none, R.string.IG_AppIcon_Rug, 0, 0),
        GREEN("CG_Icon_Green", R.drawable.ig_icon_bg_green, R.drawable.ig_icon_fg_none, R.string.IG_AppIcon_Green, 0, 0),
        NOWRUZ("IG_Icon_Nowruz", R.drawable.ig_icon_bg_nowruz, R.drawable.ig_icon_fg_none, R.string.IG_AppIcon_Nowruz, 0, 0),
        DARK("CG_Icon_Dark", R.drawable.ig_icon_bg_dark, R.drawable.ig_icon_fg_none, R.string.IG_AppIcon_Dark, 0, 0),
        MINECRAFT("IG_Icon_Minecraft", R.drawable.ig_icon_bg_minecraft, R.drawable.ig_icon_fg_none, R.string.IG_AppIcon_Minecraft, 0, 0),
        CHRISTMAS("IG_Icon_Christmas", R.drawable.ig_icon_bg_christmas, R.drawable.ig_icon_fg_none, R.string.IG_AppIcon_Christmas, 0, 0),
        HARRY_POTTER("IG_Icon_HarryPotter", R.drawable.ig_icon_bg_harrypotter, R.drawable.ig_icon_fg_none, R.string.IG_AppIcon_HarryPotter, 0, 0);

        public final String key;
        public final int background;
        public final int foreground;
        public final int title;
        public final boolean premium;

        private ComponentName componentName;

        public ComponentName getComponentName(Context ctx) {
            if (componentName == null) {
                componentName = new ComponentName(ctx.getPackageName(), "uz.unnarsx.cherrygram." + key);
            }
            return componentName;
        }

        LauncherIcon(String key, int background, int foreground, int title, int splashThemeLight, int splashThemeNight) {
            this(key, background, foreground, title, splashThemeLight, splashThemeNight, false);
        }

        LauncherIcon(String key, int background, int foreground, int title, int splashThemeLight, int splashThemeNight, boolean premium) {
            this.key = key;
            this.background = background;
            this.foreground = foreground;
            this.title = title;
            this.splashThemeLight = splashThemeLight;
            this.splashThemeNight = splashThemeNight;
            this.premium = premium;
        }

        /** Cherrygram start */
        public final int splashThemeLight;
        public final int splashThemeNight;
        /** Cherrygram finish */
    }

    /** Cherrygram start */
    private static int appliedSplashTheme;

    public static void applySeasonalIconIfNeeded() {
        if (true) return; // iGram: no automatic seasonal icon switching, the user picks the icon
        try {
            Calendar now = Calendar.getInstance();
            int month = now.get(Calendar.MONTH);
            int year = now.get(Calendar.YEAR);
            boolean winter = month == Calendar.DECEMBER || month == Calendar.JANUARY || month == Calendar.FEBRUARY;
            String season = winter ? "winter_" + (month == Calendar.DECEMBER ? year : year - 1) : "rest_" + year;

            CherrygramAppearanceConfig config = CherrygramAppearanceConfig.INSTANCE;
            if (season.equals(config.getAppIconSeason())) return;
            config.setAppIconSeason(season);

            LauncherIcon current = getCurrentIcon();
            if (winter) {
                if (current != LauncherIcon.WINTER) {
                    config.setAppIconBeforeSeason(current.name());
                    setIcon(LauncherIcon.WINTER);
                }
            } else {
                String before = config.getAppIconBeforeSeason();
                config.setAppIconBeforeSeason("");
                if (current == LauncherIcon.WINTER && before != null && !before.isEmpty()) {
                    LauncherIcon restore = LauncherIcon.CHERRY;
                    for (LauncherIcon icon : LauncherIcon.values()) {
                        if (icon.name().equals(before)) {
                            restore = icon;
                            break;
                        }
                    }
                    setIcon(restore);
                }
            }
        } catch (Exception e) {
            CherrygramLogger.e(e);
        }
    }

    public static LauncherIcon getCurrentIcon() {
        for (LauncherIcon icon : LauncherIcon.values()) {
            if (isEnabled(icon)) {
                return icon;
            }
        }
        return LauncherIcon.CHERRY;
    }

    public static void applySplashTheme(Activity activity, LauncherIcon icon) {
        if (Build.VERSION.SDK_INT < 33 || activity == null) return;
        boolean dark = Theme.getActiveTheme() != null && Theme.getActiveTheme().isDark();
        int theme = CherrygramAppearanceConfig.INSTANCE.getIconBasedSplash() ? (dark ? icon.splashThemeNight : icon.splashThemeLight) : 0;
        if (theme == 0) {
            theme = dark ? R.style.Theme_CG_Splash_Base_Night : R.style.Theme_CG_Splash_Base_Light;
        }
        if (theme == appliedSplashTheme) return;
        try {
            activity.getSplashScreen().setSplashScreenTheme(theme);
            appliedSplashTheme = theme;
        } catch (Exception e) {
            FileLog.e(e);
        }
    }
    /** Cherrygram finish */

}