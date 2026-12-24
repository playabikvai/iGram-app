package org.telegram.ui.Components;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;

import androidx.annotation.Nullable;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;

import android.util.SparseArray;

import java.util.HashMap;
import java.util.Map;

import uz.unnarsx.cherrygram.core.configs.CherrygramAppearanceConfig;
import uz.unnarsx.cherrygram.core.configs.CherrygramChatsConfig;

public class ChatActivityEnterViewAnimatedIconView extends RLottieImageView {
    private State currentState;
    private TransitState animatingState;
    private final int sizeDp;

    private boolean formatMode;
    private Drawable formatDrawable;
    private final AnimatedFloat formatProgress = new AnimatedFloat(this, 0, 320, CubicBezierInterpolator.EASE_OUT_QUINT);

    private final Map<TransitState, RLottieDrawable> stateMap = new HashMap<TransitState, RLottieDrawable>() {
        @Nullable
        @Override
        public RLottieDrawable get(@Nullable Object key) {
            RLottieDrawable obj = super.get(key);
            if (obj == null) {
                TransitState state = (TransitState) key;
                int res = state.getResource();
                RLottieDrawable rLottieDrawable = new RLottieDrawable(res, AndroidUtilities.dp(sizeDp), AndroidUtilities.dp(sizeDp));
                put(state, rLottieDrawable);
                return rLottieDrawable;
            }
            return obj;
        }
    };

    public ChatActivityEnterViewAnimatedIconView(Context context) {
        this(context, 32);
    }

    public ChatActivityEnterViewAnimatedIconView(Context context, int sizeDp) {
        super(context);
        this.sizeDp = sizeDp;
    }

    /* iGram: the iOS write bar's glyphs (Telegram iOS UI Kit by Nursey, CC BY 4.0): with the iOS input field and the iOS
     * icon set, the sticker / keyboard / mic / video-message glyphs are drawn as they are on iOS (static vectors, swapped
     * with a short fade and scale) instead of Telegram's Lottie morphs. Drawables are loaded once per glyph. */
    private boolean iosGlyphs;
    private int iosGlyphRes, iosGlyphPrevRes;
    private final SparseArray<Drawable> iosGlyphCache = new SparseArray<>();
    private final AnimatedFloat iosSwap = new AnimatedFloat(this, 0, 200, CubicBezierInterpolator.EASE_OUT_QUINT);

    private static boolean iosGlyphsEnabled() {
        return CherrygramChatsConfig.INSTANCE.getIOSMessageInputField()
                && CherrygramAppearanceConfig.INSTANCE.getIconReplacement() == CherrygramAppearanceConfig.ICON_REPLACE_IOS;
    }

    private static int iosGlyphFor(State state) {
        if (state == null) {
            return 0;
        }
        switch (state) {
            case VOICE:
                return R.drawable.ios_ic_unmute_28;
            case VIDEO:
                return R.drawable.ios_video_message_28;
            case KEYBOARD:
                return R.drawable.ios_keyboard_2_28;
            case GIF:
                return R.drawable.ios_powericongif_28;
            case STICKER:
            case SMILE:
            default:
                return R.drawable.ios_sticker_28;
        }
    }

    private Drawable iosGlyph(int res) {
        if (res == 0) {
            return null;
        }
        Drawable d = iosGlyphCache.get(res);
        if (d == null) {
            d = getContext().getResources().getDrawable(res).mutate();
            iosGlyphCache.put(res, d);
        }
        return d;
    }

    private void drawIosGlyph(Canvas canvas, int res, float alpha, float scale) {
        final Drawable d = iosGlyph(res);
        if (d == null || alpha <= 0f) {
            return;
        }
        final int w = d.getIntrinsicWidth() / 2, h = d.getIntrinsicHeight() / 2;
        final int cx = getWidth() / 2, cy = getHeight() / 2;
        d.setBounds(cx - w, cy - h, cx + w, cy + h);
        d.setColorFilter(getColorFilter());
        d.setAlpha((int) (0xFF * alpha));
        canvas.save();
        canvas.scale(scale, scale, cx, cy);
        d.draw(canvas);
        canvas.restore();
    }

    private void drawIosGlyphs(Canvas canvas) {
        final float p = iosSwap.set(1f);
        if (p < 1f && iosGlyphPrevRes != 0 && iosGlyphPrevRes != iosGlyphRes) {
            drawIosGlyph(canvas, iosGlyphPrevRes, 1f - p, 1f - 0.4f * p);
        }
        drawIosGlyph(canvas, iosGlyphRes, p, 0.6f + 0.4f * p);
    }

    public void setState(State state, boolean animate) {
        if (animate && state == currentState) {
            return;
        }
        iosGlyphs = iosGlyphsEnabled();
        if (iosGlyphs) {
            final int res = iosGlyphFor(state);
            if (res != iosGlyphRes) {
                iosGlyphPrevRes = iosGlyphRes;
                iosGlyphRes = res;
                iosSwap.set(animate && iosGlyphPrevRes != 0 ? 0f : 1f, true);
                invalidate();
            }
        }
        State fromState = currentState;
        currentState = state;
        if (!animate || fromState == null || getState(fromState, currentState) == null) {
            RLottieDrawable drawable = stateMap.get(getAnyState(currentState));
            drawable.stop();

            drawable.setProgress(state == State.VOICE && !CherrygramChatsConfig.INSTANCE.getIOSMessageInputField() ? 0.5f : 0, false);
            setAnimation(drawable);
        } else {
            TransitState transitState = getState(fromState, currentState);
            if (transitState == animatingState) {
                return;
            }

            animatingState = transitState;
            RLottieDrawable drawable = stateMap.get(transitState);
            drawable.stop();
            if (transitState == TransitState.VIDEO_TO_VOICE && !CherrygramChatsConfig.INSTANCE.getIOSMessageInputField()) {
                drawable.setCustomEndFrame(30);
                drawable.setProgress(0, false);
            } else if (transitState == TransitState.VOICE_TO_VIDEO && !CherrygramChatsConfig.INSTANCE.getIOSMessageInputField()) {
                drawable.setCustomEndFrame(60);
                drawable.setProgress(0.5f, false);
            } else {
                drawable.setProgress(0, false);
            }
            drawable.setAutoRepeat(0);
            drawable.setOnAnimationEndListener(() -> animatingState = null);
            setAnimation(drawable);
            AndroidUtilities.runOnUIThread(drawable::start);
        }

        switch (state) {
            case VOICE:
                setContentDescription(LocaleController.getString(R.string.AccDescrVoiceMessage));
                break;
            case VIDEO:
                setContentDescription(LocaleController.getString(R.string.AccDescrVideoMessage));
                break;
        }
    }

    public void setFormatMode(boolean format, boolean animated) {
        if (formatMode == format) {
            return;
        }
        formatMode = format;
        if (!animated) {
            formatProgress.set(format, true);
        }
        invalidate();
    }

    public boolean isFormatMode() {
        return formatMode;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        final float p = formatProgress.set(formatMode);
        final float cx = getWidth() / 2f, cy = getHeight() / 2f;
        if (p < 1) {
            final boolean layer = p > 0;
            if (layer) {
                canvas.saveLayerAlpha(0, 0, getWidth(), getHeight(), (int) (0xFF * (1f - p)), Canvas.ALL_SAVE_FLAG);
            } else {
                canvas.save();
            }
            final float s = 0.4f + 0.6f * (1f - p);
            canvas.scale(s, s, cx, cy);
            if (iosGlyphs && iosGlyphRes != 0) {
                drawIosGlyphs(canvas);
            } else {
                super.onDraw(canvas);
            }
            canvas.restore();
        }
        if (p > 0) {
            if (formatDrawable == null) {
                formatDrawable = getContext().getResources().getDrawable(R.drawable.msg_edit).mutate();
            }
            final int w = formatDrawable.getIntrinsicWidth() / 2, h = formatDrawable.getIntrinsicHeight() / 2;
            formatDrawable.setBounds((int) cx - w, (int) cy - h, (int) cx + w, (int) cy + h);
            formatDrawable.setColorFilter(getColorFilter());
            formatDrawable.setAlpha((int) (0xFF * p));
            canvas.save();
            final float s = 0.4f + 0.6f * p;
            canvas.scale(s, s, cx, cy);
            formatDrawable.draw(canvas);
            canvas.restore();
        }
    }

    public State getCurrentState() {
        return currentState;
    }

    private TransitState getAnyState(State from) {
        for (TransitState transitState : TransitState.values()) {
            if (transitState.firstState == from) {
                return transitState;
            }
        }
        return null;
    }

    private TransitState getState(State from, State to) {
        for (TransitState transitState : TransitState.values()) {
            if (transitState.firstState == from && transitState.secondState == to) {
                return transitState;
            }
        }
        return null;
    }

    private enum TransitState {
        VOICE_TO_VIDEO(State.VOICE, State.VIDEO),
        STICKER_TO_KEYBOARD(State.STICKER, State.KEYBOARD, R.raw.sticker_to_keyboard),
        SMILE_TO_KEYBOARD(State.SMILE, State.KEYBOARD, R.raw.smile_to_keyboard),
        VIDEO_TO_VOICE(State.VIDEO, State.VOICE),
        KEYBOARD_TO_STICKER(State.KEYBOARD, State.STICKER, R.raw.keyboard_to_sticker),
        KEYBOARD_TO_GIF(State.KEYBOARD, State.GIF, R.raw.keyboard_to_gif),
        KEYBOARD_TO_SMILE(State.KEYBOARD, State.SMILE, R.raw.keyboard_to_smile),
        GIF_TO_KEYBOARD(State.GIF, State.KEYBOARD, R.raw.gif_to_keyboard),
        GIF_TO_SMILE(State.GIF, State.SMILE, R.raw.gif_to_smile),
        SMILE_TO_GIF(State.SMILE, State.GIF, R.raw.smile_to_gif),
        SMILE_TO_STICKER(State.SMILE, State.STICKER, R.raw.smile_to_sticker),
        STICKER_TO_SMILE(State.STICKER, State.SMILE, R.raw.sticker_to_smile);

        final State firstState;
        final State secondState;
        final int resource;



        TransitState(State firstState, State secondState, int resource) {
            this.firstState = firstState;
            this.secondState = secondState;
            this.resource = resource;
        }

        /** Cherrygram start */
        TransitState(State firstState, State secondState) {
            this(firstState, secondState, 0);
        }

        int getResource() {
            if (this == VOICE_TO_VIDEO) {
                return CherrygramChatsConfig.INSTANCE.getIOSMessageInputField()
                        ? R.raw.voice_and_video_cg
                        : R.raw.voice_and_video;
            }

            if (this == VIDEO_TO_VOICE) {
                return CherrygramChatsConfig.INSTANCE.getIOSMessageInputField()
                        ? R.raw.voice_and_video_cg_2
                        : R.raw.voice_and_video;
            }

            return resource;
        }
        /** Cherrygram finish */
    }

    public enum State {
        VOICE,
        VIDEO,
        STICKER,
        KEYBOARD,
        SMILE,
        GIF
    }

    /** Cherrygram start */
    public void reloadState() {
        stateMap.clear();
        animatingState = null;
        iosGlyphRes = iosGlyphPrevRes = 0;

        if (currentState != null) {
            setState(currentState, false);
        }
    }
    /** Cherrygram finish */

}
