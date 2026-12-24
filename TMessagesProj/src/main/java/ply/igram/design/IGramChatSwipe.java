/*
 * iGram — Telegram-iOS design for Android. GPL-3.0 (see LICENSE).
 *
 * iOS two-sided chat list swipe, after Telegram-iOS ChatListItem / ItemListRevealOptionsNode:
 * dragging a row reveals coloured buttons under it (trailing: Mute, Delete, Archive; leading: Read, Pin),
 * the row settles open with a spring, a tap on a button runs it, and a full swipe past the threshold
 * runs the edge button. Mirrored in RTL. All actions are Telegram's own (the host runs them).
 *
 * Performance: no allocation while dragging or drawing (paints, drawables and arrays are created once),
 * the row moves through DialogCell's own translationX (one canvas translate), springs are androidx
 * SpringAnimation (already a dependency) driven by the Choreographer.
 */
package ply.igram.design;

import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.text.TextPaint;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;

import androidx.annotation.NonNull;
import androidx.dynamicanimation.animation.DynamicAnimation;
import androidx.dynamicanimation.animation.FloatPropertyCompat;
import androidx.dynamicanimation.animation.SpringAnimation;
import androidx.dynamicanimation.animation.SpringForce;
import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.DialogCell;
import org.telegram.ui.Components.RecyclerListView;

public final class IGramChatSwipe implements RecyclerView.OnItemTouchListener {

    public static final int NONE = 0;
    public static final int READ = 1;
    public static final int UNREAD = 2;
    public static final int PIN = 3;
    public static final int UNPIN = 4;
    public static final int MUTE = 5;
    public static final int UNMUTE = 6;
    public static final int DELETE = 7;
    public static final int ARCHIVE = 8;
    public static final int UNARCHIVE = 9;

    /** Buttons of one row, each side ordered from the screen edge inwards (index 0 = full-swipe action). */
    public static final class Actions {
        public final int[] leading = new int[2];
        public int leadingCount;
        public final int[] trailing = new int[3];
        public int trailingCount;

        public void clear() {
            leadingCount = 0;
            trailingCount = 0;
        }

        public void addLeading(int action) {
            if (leadingCount < leading.length) {
                leading[leadingCount++] = action;
            }
        }

        public void addTrailing(int action) {
            if (trailingCount < trailing.length) {
                trailing[trailingCount++] = action;
            }
        }
    }

    public interface Host {
        /** Whether this row may be swiped right now (list state, dialog type, mode). */
        boolean canSwipe(DialogCell cell);

        /** Fills the buttons for this row. */
        void fillActions(DialogCell cell, Actions out);

        /** Runs one of Telegram's own actions on the dialog. */
        void perform(long dialogId, int action);
    }

    private static Boolean enabled;

    public static boolean isEnabled() {
        Boolean value = enabled;
        if (value == null) {
            try {
                final SharedPreferences prefs = ApplicationLoader.applicationContext.getSharedPreferences("mainconfig", 0);
                value = prefs.getBoolean("igram_ios_swipe", true);
            } catch (Throwable e) {
                return true;
            }
            enabled = value;
        }
        return value;
    }

    // ---------------------------------------------------------------------------------------------
    // drawing (called from DialogCell.onDraw for the row this controller owns)

    private static IGramChatSwipe current;

    public static boolean owns(DialogCell cell) {
        return current != null && cell != null && current.cell == cell;
    }

    public static void drawActions(DialogCell cell, Canvas canvas, float offset) {
        final IGramChatSwipe c = current;
        if (c == null || c.cell != cell || offset == 0) {
            return;
        }
        c.draw(canvas, cell.getMeasuredWidth(), cell.getMeasuredHeight(), offset);
    }

    private static final FloatPropertyCompat<IGramChatSwipe> OFFSET = new FloatPropertyCompat<IGramChatSwipe>("igramSwipeOffset") {
        @Override
        public float getValue(IGramChatSwipe object) {
            return object.cell != null ? object.cell.getTranslationX() : 0f;
        }

        @Override
        public void setValue(IGramChatSwipe object, float value) {
            object.applyOffset(value);
        }
    };

    private static final FloatPropertyCompat<IGramChatSwipe> EXPAND = new FloatPropertyCompat<IGramChatSwipe>("igramSwipeExpand") {
        @Override
        public float getValue(IGramChatSwipe object) {
            return object.expand;
        }

        @Override
        public void setValue(IGramChatSwipe object, float value) {
            object.expand = value;
            if (object.cell != null) {
                object.cell.invalidate();
            }
        }
    };

    private static Paint fillPaint;
    private static TextPaint textPaint;
    private static Drawable[] icons;
    private static int iconsColor;

    private final RecyclerView listView;
    private final Host host;
    private final Actions actions = new Actions();
    private final int touchSlop;
    private final float minFlingVelocity;
    private final SpringAnimation offsetSpring;
    private final SpringAnimation expandSpring;

    private DialogCell cell;
    private long dialogId;
    private boolean open;
    private float expand;
    private boolean fullArmed;

    private DialogCell candidate;
    private boolean tracking;
    private boolean swallow;
    private boolean tapOnOpenContent;
    private int pendingTap = NONE;
    private float downX, downY, startX, startOffset;
    private VelocityTracker velocityTracker;
    private int pendingAction = NONE;
    private long pendingDialogId;

    public IGramChatSwipe(RecyclerView listView, Host host) {
        this.listView = listView;
        this.host = host;
        final ViewConfiguration vc = ViewConfiguration.get(listView.getContext());
        touchSlop = vc.getScaledTouchSlop();
        minFlingVelocity = AndroidUtilities.dp(500);

        offsetSpring = new SpringAnimation(this, OFFSET, 0f);
        offsetSpring.setSpring(new SpringForce(0f).setStiffness(520f).setDampingRatio(0.86f));
        offsetSpring.setMinimumVisibleChange(DynamicAnimation.MIN_VISIBLE_CHANGE_PIXELS);
        offsetSpring.addEndListener((animation, canceled, value, velocity) -> onOffsetSpringEnd());

        expandSpring = new SpringAnimation(this, EXPAND, 0f);
        expandSpring.setSpring(new SpringForce(0f).setStiffness(700f).setDampingRatio(0.9f));
        expandSpring.setMinimumVisibleChange(DynamicAnimation.MIN_VISIBLE_CHANGE_SCALE);

        listView.addOnItemTouchListener(this);
        listView.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrollStateChanged(@NonNull RecyclerView recyclerView, int newState) {
                if (newState == RecyclerView.SCROLL_STATE_DRAGGING && cell != null && !tracking) {
                    close(true);
                }
            }
        });
        listView.addOnChildAttachStateChangeListener(new RecyclerView.OnChildAttachStateChangeListener() {
            @Override
            public void onChildViewAttachedToWindow(@NonNull View view) {
            }

            @Override
            public void onChildViewDetachedFromWindow(@NonNull View view) {
                if (view == cell) {
                    resetNow();
                }
                if (view == candidate) {
                    candidate = null;
                }
            }
        });
    }

    /** Closes the open row, e.g. when the list changes page or the screen pauses. */
    public void close(boolean animated) {
        if (cell == null) {
            return;
        }
        if (!animated || !isValid()) {
            resetNow();
            return;
        }
        open = false;
        animateOffsetTo(0, 0);
    }

    public boolean isOpenOrSwiping() {
        return cell != null;
    }

    // ---------------------------------------------------------------------------------------------
    // touch

    private boolean isValid() {
        return cell != null && cell.getParent() == listView && cell.getDialogId() == dialogId;
    }

    @Override
    public boolean onInterceptTouchEvent(@NonNull RecyclerView rv, @NonNull MotionEvent e) {
        final int action = e.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            tracking = false;
            swallow = false;
            tapOnOpenContent = false;
            pendingTap = NONE;
            candidate = null;
            downX = e.getX();
            downY = e.getY();
            if (cell != null && (!isValid() || !open)) {
                // a row still sliding back (or left over from an interrupted gesture) finishes at once,
                // so a quick tap right after a swipe is never lost
                resetNow();
            }
            final View child = rv.findChildViewUnder(downX, downY);
            if (cell != null) {
                if (child == cell && open) {
                    offsetSpring.cancel();
                    final int hit = hitButton(downX - cell.getLeft(), cell.getMeasuredWidth(), cell.getTranslationX());
                    if (hit != NONE) {
                        pendingTap = hit;
                    } else {
                        tapOnOpenContent = true;
                    }
                    candidate = cell;
                    startOffset = cell.getTranslationX();
                    startX = downX;
                    obtainVelocity(e);
                    disallowParents(rv);
                    return true;
                }
                // iOS: the first touch anywhere else just closes the open row
                close(true);
                swallow = true;
                disallowParents(rv);
                return true;
            }
            if (child instanceof DialogCell && host.canSwipe((DialogCell) child)) {
                candidate = (DialogCell) child;
                startOffset = 0;
                obtainVelocity(e);
            }
            return false;
        }
        if (candidate == null) {
            return false;
        }
        if (velocityTracker != null) {
            velocityTracker.addMovement(e);
        }
        if (action == MotionEvent.ACTION_MOVE) {
            if (rv.getScrollState() == RecyclerView.SCROLL_STATE_DRAGGING) {
                candidate = null;
                return false;
            }
            final float dx = e.getX() - downX;
            final float dy = e.getY() - downY;
            if (Math.abs(dx) > touchSlop && Math.abs(dx) > Math.abs(dy) * 1.5f) {
                if (!beginTracking(candidate, dx)) {
                    candidate = null;
                    return false;
                }
                startX = e.getX();
                return true;
            } else if (Math.abs(dy) > touchSlop) {
                candidate = null;
            }
        } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            candidate = null;
            recycleVelocity();
        }
        return false;
    }

    @Override
    public void onTouchEvent(@NonNull RecyclerView rv, @NonNull MotionEvent e) {
        final int action = e.getActionMasked();
        if (swallow) {
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                swallow = false;
            }
            return;
        }
        if (velocityTracker != null) {
            velocityTracker.addMovement(e);
        }
        switch (action) {
            case MotionEvent.ACTION_MOVE: {
                if (cell == null) {
                    return;
                }
                if (!tracking) {
                    if (Math.abs(e.getX() - downX) > touchSlop) {
                        pendingTap = NONE;
                        tapOnOpenContent = false;
                        tracking = true;
                        startX = e.getX();
                        startOffset = cell.getTranslationX();
                        disallowParents(rv);
                    }
                    return;
                }
                float offset = clampOffset(startOffset + (e.getX() - startX));
                applyOffset(offset);
                updateArmed(offset);
                return;
            }
            case MotionEvent.ACTION_UP: {
                if (tracking) {
                    tracking = false;
                    float vx = 0;
                    if (velocityTracker != null) {
                        velocityTracker.computeCurrentVelocity(1000);
                        vx = velocityTracker.getXVelocity();
                    }
                    settle(vx, true);
                } else if (pendingTap != NONE && isValid()) {
                    final int tapped = pendingTap;
                    pendingTap = NONE;
                    IGramHaptics.selection(cell);
                    runAfterClose(tapped);
                } else if (tapOnOpenContent) {
                    close(true);
                }
                finishGesture();
                return;
            }
            case MotionEvent.ACTION_CANCEL: {
                if (tracking) {
                    tracking = false;
                    settle(0, false);
                }
                finishGesture();
                return;
            }
        }
    }

    @Override
    public void onRequestDisallowInterceptTouchEvent(boolean disallowIntercept) {
    }

    private void finishGesture() {
        tracking = false;
        candidate = null;
        pendingTap = NONE;
        tapOnOpenContent = false;
        recycleVelocity();
    }

    private void obtainVelocity(MotionEvent e) {
        recycleVelocity();
        velocityTracker = VelocityTracker.obtain();
        velocityTracker.addMovement(e);
    }

    private void recycleVelocity() {
        if (velocityTracker != null) {
            velocityTracker.recycle();
            velocityTracker = null;
        }
    }

    /**
     * Keeps the parents (folder pager, fragment back swipe) from taking the gesture and tells the list's other
     * item-touch listeners to drop their pending press / long press (RecyclerListView cancels its click runnables).
     */
    private void disallowParents(RecyclerView rv) {
        rv.requestDisallowInterceptTouchEvent(true);
        if (rv instanceof RecyclerListView) {
            try {
                ((RecyclerListView) rv).cancelClickRunnables(true);
            } catch (Throwable ignore) {
            }
        }
    }

    private boolean beginTracking(DialogCell row, float dx) {
        if (current != null && current != this && current.cell != null) {
            current.resetNow();
        }
        if (cell != row) {
            resetNow();
        }
        actions.clear();
        try {
            host.fillActions(row, actions);
        } catch (Throwable e) {
            actions.clear();
        }
        if (startOffset == 0 && sideCount(dx < 0) == 0) {
            return false;
        }
        cell = row;
        dialogId = row.getDialogId();
        current = this;
        tracking = true;
        pendingTap = NONE;
        tapOnOpenContent = false;
        fullArmed = false;
        offsetSpring.cancel();
        disallowParents(listView);
        return true;
    }

    // ---------------------------------------------------------------------------------------------
    // geometry

    private static boolean rtl() {
        return LocaleController.isRTL;
    }

    /** Buttons revealed on the right side (row moved left) or on the left side. */
    private int sideCount(boolean rightSide) {
        final boolean trailing = rightSide != rtl();
        return trailing ? actions.trailingCount : actions.leadingCount;
    }

    private int sideAction(boolean rightSide, int index) {
        final boolean trailing = rightSide != rtl();
        return trailing ? actions.trailing[index] : actions.leading[index];
    }

    private static int buttonWidth() {
        return AndroidUtilities.dp(74);
    }

    private float openWidth(boolean rightSide) {
        return sideCount(rightSide) * buttonWidth();
    }

    private float fullThreshold(boolean rightSide) {
        final int width = cell != null ? cell.getMeasuredWidth() : listView.getMeasuredWidth();
        return Math.min(width - AndroidUtilities.dp(40), Math.max(openWidth(rightSide) + AndroidUtilities.dp(64), width * 0.5f));
    }

    private float clampOffset(float offset) {
        final boolean rightSide = offset < 0;
        if (sideCount(rightSide) == 0) {
            return 0;
        }
        final int width = cell.getMeasuredWidth();
        final float limit = width - AndroidUtilities.dp(8);
        final float abs = Math.abs(offset);
        return abs > limit ? Math.signum(offset) * limit : offset;
    }

    private void updateArmed(float offset) {
        final boolean rightSide = offset < 0;
        final boolean armed = sideCount(rightSide) > 0 && Math.abs(offset) >= fullThreshold(rightSide);
        if (armed != fullArmed) {
            fullArmed = armed;
            if (armed) {
                IGramHaptics.threshold(cell);
            } else {
                IGramHaptics.thresholdRelease(cell);
            }
            expandSpring.animateToFinalPosition(armed ? 1f : 0f);
        }
    }

    private void settle(float vx, boolean allowFull) {
        if (cell == null) {
            return;
        }
        final float offset = cell.getTranslationX();
        if (offset == 0) {
            resetNow();
            return;
        }
        final boolean rightSide = offset < 0;
        final float abs = Math.abs(offset);
        final float openW = openWidth(rightSide);
        if (allowFull && fullArmed && sideCount(rightSide) > 0) {
            final int edge = sideAction(rightSide, 0);
            fullArmed = false;
            runAfterClose(edge, vx);
            return;
        }
        final boolean flingOut = rightSide ? vx < -minFlingVelocity : vx > minFlingVelocity;
        final boolean flingIn = rightSide ? vx > minFlingVelocity : vx < -minFlingVelocity;
        if (openW > 0 && !flingIn && (flingOut || abs > openW * 0.5f)) {
            open = true;
            animateOffsetTo(rightSide ? -openW : openW, vx);
        } else {
            open = false;
            animateOffsetTo(0, vx);
        }
        if (fullArmed) {
            fullArmed = false;
        }
        expandSpring.animateToFinalPosition(0f);
    }

    /** iOS: the row slides back, then the action runs (so list updates never fight the animation). */
    private void runAfterClose(int action, float velocity) {
        if (cell == null) {
            return;
        }
        pendingAction = action;
        pendingDialogId = dialogId;
        open = false;
        animateOffsetTo(0, velocity);
    }

    private void runAfterClose(int action) {
        runAfterClose(action, 0);
    }

    private void animateOffsetTo(float target, float velocity) {
        if (cell == null) {
            return;
        }
        if (cell.getTranslationX() == target) {
            onOffsetSpringEnd();
            return;
        }
        offsetSpring.cancel();
        offsetSpring.setStartVelocity(velocity);
        offsetSpring.animateToFinalPosition(target);
    }

    private void onOffsetSpringEnd() {
        if (cell != null && cell.getTranslationX() == 0 && !tracking) {
            clearRow();
        }
        runPending();
    }

    private void runPending() {
        if (pendingAction != NONE) {
            final int a = pendingAction;
            final long did = pendingDialogId;
            pendingAction = NONE;
            pendingDialogId = 0;
            try {
                host.perform(did, a);
            } catch (Throwable e) {
                org.telegram.messenger.FileLog.e(e);
            }
        }
    }

    private void applyOffset(float value) {
        if (cell != null) {
            cell.setTranslationX(value);
        }
    }

    private void clearRow() {
        final DialogCell row = cell;
        cell = null;
        open = false;
        expand = 0;
        fullArmed = false;
        expandSpring.cancel();
        if (current == this) {
            current = null;
        }
        if (row != null) {
            row.setTranslationX(0);
            row.igramClearSwipe();
        }
    }

    /** Immediate reset without animation (detach, page change, other row). */
    private void resetNow() {
        offsetSpring.cancel(); // its end listener may run a pending action and clear the row
        if (cell != null) {
            clearRow();
        }
        runPending();
    }

    private int hitButton(float x, int width, float offset) {
        if (offset == 0) {
            return NONE;
        }
        final boolean rightSide = offset < 0;
        final int n = sideCount(rightSide);
        if (n == 0) {
            return NONE;
        }
        final float abs = Math.abs(offset);
        final float distFromEdge = rightSide ? width - x : x;
        if (distFromEdge < 0 || distFromEdge > abs) {
            return NONE;
        }
        int index = (int) (distFromEdge / (abs / n));
        if (index >= n) {
            index = n - 1;
        }
        return sideAction(rightSide, index);
    }

    // ---------------------------------------------------------------------------------------------
    // paint

    private static void ensurePaints() {
        if (fillPaint == null) {
            fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            textPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
            textPaint.setColor(0xffffffff);
            textPaint.setTextAlign(Paint.Align.CENTER);
            icons = new Drawable[UNARCHIVE + 1];
        }
        textPaint.setTextSize(AndroidUtilities.dp(13));
        final Typeface tf = AndroidUtilities.bold();
        if (textPaint.getTypeface() != tf) {
            textPaint.setTypeface(tf);
        }
    }

    private static int iconRes(int action) {
        switch (action) {
            case READ: return R.drawable.msg_markread;
            case UNREAD: return R.drawable.msg_markunread;
            case PIN: return R.drawable.msg_pin;
            case UNPIN: return R.drawable.msg_unpin;
            case MUTE: return R.drawable.msg_mute;
            case UNMUTE: return R.drawable.msg_unmute;
            case DELETE: return R.drawable.msg_delete;
            case ARCHIVE: return R.drawable.msg_archive;
            case UNARCHIVE: return R.drawable.msg_unarchive;
        }
        return 0;
    }

    private static String label(int action) {
        switch (action) {
            case READ: return LocaleController.getString(R.string.SwipeMarkAsRead);
            case UNREAD: return LocaleController.getString(R.string.SwipeMarkAsUnread);
            case PIN: return LocaleController.getString(R.string.SwipePin);
            case UNPIN: return LocaleController.getString(R.string.SwipeUnpin);
            case MUTE: return LocaleController.getString(R.string.SwipeMute);
            case UNMUTE: return LocaleController.getString(R.string.SwipeUnmute);
            case DELETE: return LocaleController.getString(R.string.SwipeDeleteChat);
            case ARCHIVE: return LocaleController.getString(R.string.Archive);
            case UNARCHIVE: return LocaleController.getString(R.string.Unarchive);
        }
        return "";
    }

    /** Telegram-iOS itemDisclosureActions colours (day / dark). */
    private static int color(int action, boolean dark) {
        switch (action) {
            case READ:
            case UNREAD:
                return dark ? 0xff666666 : 0xff4892f2; // neutral1
            case PIN:
            case UNPIN:
                return dark ? 0xff08a723 : 0xff00c900; // constructive
            case MUTE:
            case UNMUTE:
                return dark ? 0xffcd7800 : 0xfff09a37; // neutral2
            case DELETE:
                return dark ? 0xffc70c0c : 0xffff3824; // destructive
            case ARCHIVE:
            case UNARCHIVE:
                return dark ? 0xff666666 : 0xffbcbcc3; // inactive
        }
        return 0xff8e8e93;
    }

    private static Drawable icon(int action) {
        Drawable d = icons[action];
        if (d == null) {
            final int res = iconRes(action);
            if (res == 0) {
                return null;
            }
            d = ApplicationLoader.applicationContext.getResources().getDrawable(res).mutate();
            d.setColorFilter(new PorterDuffColorFilter(0xffffffff, PorterDuff.Mode.SRC_IN));
            icons[action] = d;
        }
        return d;
    }

    private void draw(Canvas canvas, int width, int height, float offset) {
        final boolean rightSide = offset < 0;
        final int n = sideCount(rightSide);
        if (n == 0) {
            return;
        }
        ensurePaints();
        final boolean dark = Theme.isCurrentThemeDark();
        final float abs = Math.abs(offset);
        final float slot = abs / n;
        // the edge button grows over the others once the full swipe is armed
        final float edgeWidth = slot + (abs - slot) * expand;
        final float otherWidth = n > 1 ? (abs - edgeWidth) / (n - 1) : 0;
        final int bw = buttonWidth();
        final int iconSize = AndroidUtilities.dp(24);
        final float textY = height / 2f + AndroidUtilities.dp(18);
        final float iconTop = height / 2f - AndroidUtilities.dp(20);

        canvas.save();
        if (rightSide) {
            canvas.clipRect(width - abs - AndroidUtilities.dp(8), 0, width, height);
        } else {
            canvas.clipRect(0, 0, abs, height);
        }
        // draw inner buttons first so the edge button slides over them
        for (int i = n - 1; i >= 0; i--) {
            final float w = i == 0 ? edgeWidth : otherWidth;
            final float from = i == 0 ? 0 : edgeWidth + (i - 1) * otherWidth; // distance from the screen edge
            final float to = from + w;
            final int a = sideAction(rightSide, i);
            float left, right;
            if (rightSide) {
                left = width - to;
                right = width - from;
                if (i == n - 1) {
                    left -= AndroidUtilities.dp(8); // under the row's rounded corner
                }
            } else {
                left = from;
                right = to;
            }
            fillPaint.setColor(color(a, dark));
            canvas.drawRect(left, 0, right, height, fillPaint);

            // content sticks to the row side of its button, like iOS
            float cx;
            if (i == 0 && expand > 0) {
                final float normal = rightSide ? width - slot / 2f : slot / 2f;
                final float stuck = rightSide ? width - abs + bw / 2f : abs - bw / 2f;
                cx = normal + (stuck - normal) * expand;
            } else {
                cx = rightSide ? width - from - w / 2f : from + w / 2f;
            }
            final float visible = Math.min(1f, Math.max(0f, (w - AndroidUtilities.dp(16)) / AndroidUtilities.dp(32)));
            if (visible <= 0f) {
                continue;
            }
            final int alpha = (int) (255 * visible);
            final Drawable d = icon(a);
            if (d != null) {
                final int il = (int) (cx - iconSize / 2f);
                final int it = (int) iconTop;
                d.setBounds(il, it, il + iconSize, it + iconSize);
                d.setAlpha(alpha);
                d.draw(canvas);
            }
            textPaint.setAlpha(alpha);
            canvas.drawText(label(a), cx, textY, textPaint);
        }
        canvas.restore();
    }
}
