/*
 * iGram — Screenshot Tag Option B (Item 17). GPL-3.0 (see LICENSE).
 *
 * Replaces/masks the status bar strip on newly saved screenshots with a crisp iOS-style
 * #0A84FF rounded pill featuring a vector-drawn white paper-plane glyph and "TELEGRAM" label.
 * Runs off the main thread via Utilities.globalQueue with safe storage/permission guards.
 */
package ply.igram.screenshot;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.database.ContentObserver;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.view.View;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.Utilities;
import org.telegram.ui.ActionBar.Theme;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Locale;

import uz.unnarsx.cherrygram.core.configs.CherrygramAppearanceConfig;

public final class IGramScreenshotTag {

    public static final int PILL_COLOR = 0xFF0A84FF;
    public static final String PILL_LABEL = "TELEGRAM";

    private static volatile ContentObserver activeObserver;
    private static volatile String lastTaggedKey;

    private IGramScreenshotTag() {
    }

    public static boolean isEnabled() {
        return CherrygramAppearanceConfig.INSTANCE.getScreenshotTag();
    }

    /**
     * Produces a tagged copy of {@code source} with the top status bar strip masked cleanly
     * and overlaid with the iOS-style #0A84FF TELEGRAM pill + paper-plane glyph.
     */
    public static Bitmap applyTag(Bitmap source, int statusBarHeightPx) {
        if (source == null || source.isRecycled()) {
            return null;
        }
        final int w = source.getWidth();
        final int h = source.getHeight();
        if (w <= 0 || h <= 0) {
            return null;
        }
        final int stripH = Math.max(Math.min(statusBarHeightPx, h / 6), Math.max(36, Math.round(h * 0.036f)));

        final Bitmap out = source.isMutable() && source.getConfig() == Bitmap.Config.ARGB_8888
                ? source
                : source.copy(Bitmap.Config.ARGB_8888, true);
        if (out == null) {
            return null;
        }

        final Canvas canvas = new Canvas(out);
        // Sample average color just beneath the status bar so the masked strip blends seamlessly
        final int sampleY = Math.min(h - 1, stripH + 6);
        final int leftPx = out.getPixel(Math.min(w - 1, Math.max(0, w / 8)), sampleY);
        final int midPx = out.getPixel(w / 2, sampleY);
        final int rightPx = out.getPixel(Math.min(w - 1, Math.max(0, (w * 7) / 8)), sampleY);
        final int maskColor = Color.rgb(
                (Color.red(leftPx) + Color.red(midPx) + Color.red(rightPx)) / 3,
                (Color.green(leftPx) + Color.green(midPx) + Color.green(rightPx)) / 3,
                (Color.blue(leftPx) + Color.blue(midPx) + Color.blue(rightPx)) / 3
        );

        final Paint maskPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        maskPaint.setColor(maskColor);
        canvas.drawRect(0, 0, w, stripH, maskPaint);

        drawPillOnCanvas(canvas, w / 2f, stripH / 2f, stripH * 0.62f);
        return out;
    }

    /** Draws the centered #0A84FF pill with vector paper-plane glyph and "TELEGRAM" text. */
    private static void drawPillOnCanvas(Canvas canvas, float cx, float cy, float pillHeight) {
        final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        textPaint.setColor(Color.WHITE);
        textPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        textPaint.setTextSize(pillHeight * 0.48f);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            textPaint.setLetterSpacing(0.06f);
        }

        final float textWidth = textPaint.measureText(PILL_LABEL);
        final float iconSize = pillHeight * 0.48f;
        final float gap = pillHeight * 0.20f;
        final float padH = pillHeight * 0.44f;
        final float pillWidth = padH * 2f + iconSize + gap + textWidth;
        final float radius = pillHeight / 2f;

        final RectF rect = new RectF(
                cx - pillWidth / 2f,
                cy - radius,
                cx + pillWidth / 2f,
                cy + radius
        );

        final Paint pillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        pillPaint.setColor(PILL_COLOR);
        canvas.drawRoundRect(rect, radius, radius, pillPaint);

        // Paper-plane vector glyph
        final float iconLeft = rect.left + padH;
        final float iconTop = cy - iconSize / 2f;
        final Path plane = new Path();
        plane.moveTo(iconLeft, iconTop + iconSize * 0.50f);
        plane.lineTo(iconLeft + iconSize, iconTop + iconSize * 0.08f);
        plane.lineTo(iconLeft + iconSize * 0.78f, iconTop + iconSize * 0.92f);
        plane.lineTo(iconLeft + iconSize * 0.46f, iconTop + iconSize * 0.64f);
        plane.lineTo(iconLeft + iconSize * 0.78f, iconTop + iconSize * 0.26f);
        plane.lineTo(iconLeft + iconSize * 0.34f, iconTop + iconSize * 0.56f);
        plane.close();

        final Paint iconPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        iconPaint.setColor(Color.WHITE);
        iconPaint.setStyle(Paint.Style.FILL);
        canvas.drawPath(plane, iconPaint);

        final Paint.FontMetrics fm = textPaint.getFontMetrics();
        final float textX = iconLeft + iconSize + gap;
        final float textY = cy - (fm.ascent + fm.descent) / 2f;
        canvas.drawText(PILL_LABEL, textX, textY, textPaint);
    }

    /** Creates a clean live preview View for iGram Preferences showing the tagged status bar strip. */
    public static View createPreviewView(Context context) {
        return new View(context) {
            private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final RectF cardRect = new RectF();

            @Override
            protected void onDraw(Canvas canvas) {
                super.onDraw(canvas);
                final int w = getWidth();
                final int h = getHeight();
                if (w <= 0 || h <= 0) return;

                final float padH = AndroidUtilities.dp(20);
                final float padV = AndroidUtilities.dp(12);
                cardRect.set(padH, padV, w - padH, h - padV);

                final boolean dark = !Theme.isCurrentThemeDay();
                bgPaint.setColor(dark ? 0xFF1C1C1E : 0xFFF2F2F7);
                canvas.drawRoundRect(cardRect, AndroidUtilities.dp(14), AndroidUtilities.dp(14), bgPaint);

                borderPaint.setStyle(Paint.Style.STROKE);
                borderPaint.setStrokeWidth(AndroidUtilities.dp(1));
                borderPaint.setColor(dark ? 0x22FFFFFF : 0x1A000000);
                canvas.drawRoundRect(cardRect, AndroidUtilities.dp(14), AndroidUtilities.dp(14), borderPaint);

                drawPillOnCanvas(canvas, cardRect.centerX(), cardRect.centerY(), AndroidUtilities.dp(24));

                // Subtle mock time on the left edge (masked-away contrast indicator)
                labelPaint.setColor(dark ? 0x66FFFFFF : 0x55000000);
                labelPaint.setTextSize(AndroidUtilities.dp(11));
                labelPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.NORMAL));
                final Paint.FontMetrics fm = labelPaint.getFontMetrics();
                final float ty = cardRect.centerY() - (fm.ascent + fm.descent) / 2f;
                canvas.drawText("• • •", cardRect.left + AndroidUtilities.dp(16), ty, labelPaint);
                final String rightHint = "iGram";
                canvas.drawText(rightHint, cardRect.right - AndroidUtilities.dp(16) - labelPaint.measureText(rightHint), ty, labelPaint);
            }
        };
    }

    /** Asynchronously tags a newly saved MediaStore screenshot URI off the main thread. */
    public static void tagScreenshotUriAsync(Context context, Uri uri, int statusBarHeightPx) {
        if (context == null || uri == null || !isEnabled()) {
            return;
        }
        final Context appContext = context.getApplicationContext();
        final String key = uri.toString();
        if (key.equals(lastTaggedKey)) {
            return;
        }
        Utilities.globalQueue.postRunnable(() -> {
            try {
                final ContentResolver resolver = appContext.getContentResolver();
                final Bitmap decoded;
                try (InputStream is = resolver.openInputStream(uri)) {
                    if (is == null) return;
                    final BitmapFactory.Options opts = new BitmapFactory.Options();
                    opts.inMutable = true;
                    opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
                    decoded = BitmapFactory.decodeStream(is, null, opts);
                }
                if (decoded == null) return;

                final Bitmap tagged = applyTag(decoded, statusBarHeightPx);
                if (tagged == null) return;

                try (OutputStream os = resolver.openOutputStream(uri, "wt")) {
                    if (os == null) return;
                    tagged.compress(Bitmap.CompressFormat.PNG, 100, os);
                    os.flush();
                }
                lastTaggedKey = key;

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    try {
                        final ContentValues values = new ContentValues();
                        values.put(MediaStore.Images.Media.IS_PENDING, 0);
                        resolver.update(uri, values, null, null);
                    } catch (Throwable ignored) {
                    }
                }
            } catch (SecurityException se) {
                FileLog.e("IGramScreenshotTag: storage permission denied for " + key, se);
            } catch (Throwable e) {
                FileLog.e(e);
            }
        });
    }

    /** Asynchronously tags a direct screenshot File off the main thread. */
    public static void tagScreenshotFileAsync(File file, int statusBarHeightPx) {
        if (file == null || !file.exists() || !isEnabled()) {
            return;
        }
        final String key = file.getAbsolutePath();
        if (key.equals(lastTaggedKey)) {
            return;
        }
        Utilities.globalQueue.postRunnable(() -> {
            try {
                final BitmapFactory.Options opts = new BitmapFactory.Options();
                opts.inMutable = true;
                opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
                final Bitmap decoded = BitmapFactory.decodeFile(key, opts);
                if (decoded == null) return;

                final Bitmap tagged = applyTag(decoded, statusBarHeightPx);
                if (tagged == null) return;

                try (FileOutputStream fos = new FileOutputStream(file)) {
                    tagged.compress(Bitmap.CompressFormat.PNG, 100, fos);
                    fos.flush();
                }
                lastTaggedKey = key;
            } catch (SecurityException se) {
                FileLog.e("IGramScreenshotTag: file permission denied for " + key, se);
            } catch (Throwable e) {
                FileLog.e(e);
            }
        });
    }

    /** Starts safely observing newly added screenshots in MediaStore when enabled. */
    public static synchronized void startObserving(Context context) {
        if (context == null || activeObserver != null) {
            return;
        }
        try {
            final Context appContext = context.getApplicationContext();
            final ContentObserver observer = new ContentObserver(new Handler(Looper.getMainLooper())) {
                @Override
                public void onChange(boolean selfChange, Uri uri) {
                    super.onChange(selfChange, uri);
                    if (!isEnabled() || uri == null) {
                        return;
                    }
                    Utilities.globalQueue.postRunnable(() -> {
                        try {
                            final String[] proj = new String[] {
                                    MediaStore.Images.Media.DISPLAY_NAME,
                                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                                            ? MediaStore.Images.Media.RELATIVE_PATH
                                            : MediaStore.Images.Media.DATA
                            };
                            try (Cursor c = appContext.getContentResolver().query(uri, proj, null, null, null)) {
                                if (c != null && c.moveToFirst()) {
                                    final String name = c.getString(0);
                                    final String path = c.getString(1);
                                    final String combined = ((name != null ? name : "") + " " + (path != null ? path : "")).toLowerCase(Locale.US);
                                    if (combined.contains("screenshot")) {
                                        tagScreenshotUriAsync(appContext, uri, AndroidUtilities.statusBarHeight);
                                    }
                                }
                            }
                        } catch (Throwable e) {
                            FileLog.e(e);
                        }
                    });
                }
            };
            appContext.getContentResolver().registerContentObserver(
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                    true,
                    observer
            );
            activeObserver = observer;
        } catch (Throwable e) {
            FileLog.e(e);
        }
    }

    /** Stops observing MediaStore screenshots. */
    public static synchronized void stopObserving(Context context) {
        if (activeObserver == null || context == null) {
            return;
        }
        try {
            context.getApplicationContext().getContentResolver().unregisterContentObserver(activeObserver);
        } catch (Throwable e) {
            FileLog.e(e);
        } finally {
            activeObserver = null;
        }
    }
}
