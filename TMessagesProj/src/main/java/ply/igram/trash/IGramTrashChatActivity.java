/*
 * iGram — Trash, one chat: that chat's kept messages in order, drawn with Telegram's own ChatMessageCell on the chat
 * wallpaper. Read-only (no input field). Photos, videos, voice and round videos play from the copy kept on the
 * device; timed / view-once media is shown without its timer. Long-press: copy, save to Saved Messages, delete.
 * GPL-3.0 (see LICENSE).
 */
package ply.igram.trash;

import android.content.Context;
import android.graphics.Color;
import android.media.MediaPlayer;
import android.os.Bundle;
import android.text.TextUtils;
import android.text.style.CharacterStyle;
import android.text.style.URLSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.AccountInstance;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MediaController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.R;
import org.telegram.messenger.SendMessagesHelper;
import org.telegram.messenger.browser.Browser;
import org.telegram.tgnet.TLObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.ChatActionCell;
import org.telegram.ui.Cells.ChatMessageCell;
import org.telegram.ui.Components.AvatarDrawable;
import org.telegram.ui.Components.BackupImageView;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.Components.SizeNotifierFrameLayout;
import org.telegram.ui.Components.URLSpanNoUnderline;
import org.telegram.ui.DialogsActivity;
import org.telegram.ui.PhotoViewer;
import org.telegram.ui.ProfileActivity;

import java.io.File;
import java.util.ArrayList;
import java.util.Calendar;

public class IGramTrashChatActivity extends BaseFragment {

    private static final int TYPE_MESSAGE = 0;
    private static final int TYPE_DATE = 1;

    private static final int FILTER_ALL = 0;
    private static final int FILTER_PHOTOS = 1;
    private static final int FILTER_VIDEOS = 2;
    private static final int FILTER_VOICE = 3;
    private static final int FILTER_MESSAGES = 4;

    private final long dialogId;
    private final ArrayList<IGramTrash.Item> allItems = new ArrayList<>();
    private final ArrayList<Row> rows = new ArrayList<>();
    private RecyclerListView listView;
    private TextView emptyView;
    private TextView[] filterViews;
    private int activeFilter = FILTER_ALL;
    private Adapter adapter;

    private MediaPlayer localPlayer;
    private long playingRowId = -1;

    private static final class Row {
        int type;
        int date;
        IGramTrash.Item item;
        MessageObject messageObject;
    }

    private final PhotoViewer.PhotoViewerProvider photoProvider = new PhotoViewer.EmptyPhotoViewerProvider();

    public IGramTrashChatActivity(long dialogId) {
        this.dialogId = dialogId;
    }

    @Override
    public View createView(Context context) {
        Theme.createChatResources(context, false);
        actionBar.setBackButtonImage(R.drawable.ic_ab_back);
        actionBar.setAllowOverlayTitle(false);
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override
            public void onItemClick(int id) {
                if (id == -1) {
                    finishFragment();
                }
            }
        });

        // Header: circular user avatar + name + subtitle (tap to open profile)
        final boolean rtl = LocaleController.isRTL;
        final FrameLayout header = new FrameLayout(context);
        header.setBackground(Theme.createSelectorDrawable(Theme.getColor(Theme.key_actionBarDefaultSelector), 1));
        header.setOnClickListener(v -> openProfile(dialogId));

        final BackupImageView avatarView = new BackupImageView(context);
        avatarView.setRoundRadius(AndroidUtilities.dp(20));
        final AvatarDrawable avatarDrawable = new AvatarDrawable();
        final TLObject peer = IGramTrashActivity.peerOf(currentAccount, dialogId);
        final String displayName = IGramTrashActivity.nameOf(currentAccount, dialogId);
        if (peer instanceof TLRPC.User) {
            avatarDrawable.setInfo(currentAccount, (TLRPC.User) peer);
        } else if (peer instanceof TLRPC.Chat) {
            avatarDrawable.setInfo(currentAccount, (TLRPC.Chat) peer);
        } else {
            avatarDrawable.setInfo(dialogId, displayName, null);
        }
        avatarView.setForUserOrChat(peer, avatarDrawable);
        header.addView(avatarView, LayoutHelper.createFrame(38, 38, (rtl ? Gravity.RIGHT : Gravity.LEFT) | Gravity.CENTER_VERTICAL, rtl ? 0 : 4, 0, rtl ? 4 : 0, 0));

        final LinearLayout titles = new LinearLayout(context);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.setGravity(Gravity.CENTER_VERTICAL);
        final TextView titleView = new TextView(context);
        titleView.setText(displayName);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 17);
        titleView.setTypeface(AndroidUtilities.bold());
        titleView.setTextColor(Theme.getColor(Theme.key_actionBarDefaultTitle));
        titleView.setSingleLine(true);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        titles.addView(titleView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));

        final TextView subtitleView = new TextView(context);
        subtitleView.setText(LocaleController.getString(R.string.IG_TrashOpen));
        subtitleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        subtitleView.setTextColor(Theme.getColor(Theme.key_actionBarDefaultSubtitle));
        subtitleView.setSingleLine(true);
        subtitleView.setEllipsize(TextUtils.TruncateAt.END);
        titles.addView(subtitleView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));

        header.addView(titles, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, (rtl ? Gravity.RIGHT : Gravity.LEFT) | Gravity.CENTER_VERTICAL, rtl ? 8 : 50, 0, rtl ? 50 : 8, 0));
        actionBar.addView(header, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT, Gravity.TOP | (rtl ? Gravity.RIGHT : Gravity.LEFT), rtl ? 12 : 56, 0, rtl ? 56 : 12, 0));

        final SizeNotifierFrameLayout frame = new SizeNotifierFrameLayout(context);
        frame.setOccupyStatusBar(false);
        frame.setBackgroundImage(Theme.getCachedWallpaper(), Theme.isWallpaperMotion());
        frame.setClipChildren(false);
        frame.setClipToPadding(false);

        listView = new RecyclerListView(context);
        final LinearLayoutManager layoutManager = new LinearLayoutManager(context, LinearLayoutManager.VERTICAL, false);
        layoutManager.setStackFromEnd(true);
        listView.setLayoutManager(layoutManager);
        listView.setVerticalScrollBarEnabled(true);
        listView.setClipToPadding(false);
        listView.setBackgroundColor(Color.TRANSPARENT);
        listView.setPadding(0, AndroidUtilities.dp(6), 0, AndroidUtilities.dp(60));
        listView.setAdapter(adapter = new Adapter(context));
        frame.addView(listView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));

        emptyView = new TextView(context);
        emptyView.setText(LocaleController.getString(R.string.IG_TrashEmpty));
        emptyView.setTextColor(Theme.getColor(Theme.key_chat_serviceText));
        emptyView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
        emptyView.setGravity(Gravity.CENTER);
        emptyView.setVisibility(View.GONE);
        frame.addView(emptyView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT, Gravity.CENTER, 32, 0, 32, 52));

        // Floating bottom filter bar (replaces input bar): All / Photos / Videos / Voice / Messages
        final FrameLayout barContainer = new FrameLayout(context);
        barContainer.setBackground(Theme.createRoundRectDrawable(AndroidUtilities.dp(22), Theme.getColor(Theme.key_chat_messagePanelBackground)));
        barContainer.setElevation(AndroidUtilities.dp(4));

        final HorizontalScrollView filterScroll = new HorizontalScrollView(context);
        filterScroll.setHorizontalScrollBarEnabled(false);
        final LinearLayout filterRow = new LinearLayout(context);
        filterRow.setOrientation(LinearLayout.HORIZONTAL);
        filterRow.setGravity(Gravity.CENTER_VERTICAL);
        filterRow.setPadding(AndroidUtilities.dp(8), AndroidUtilities.dp(5), AndroidUtilities.dp(8), AndroidUtilities.dp(5));
        final String[] filterLabels = {
                LocaleController.getString(R.string.FilterAllChatsShort),
                LocaleController.getString(R.string.AutoDownloadPhotos),
                LocaleController.getString(R.string.AutoDownloadVideos),
                LocaleController.getString(R.string.Voice),
                LocaleController.getString(R.string.SearchMessages)
        };
        filterViews = new TextView[filterLabels.length];
        for (int i = 0; i < filterLabels.length; i++) {
            final int idx = i;
            final TextView pill = new TextView(context);
            pill.setText(filterLabels[i]);
            pill.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
            pill.setTypeface(AndroidUtilities.bold());
            pill.setSingleLine(true);
            pill.setGravity(Gravity.CENTER);
            pill.setPadding(AndroidUtilities.dp(12), AndroidUtilities.dp(6), AndroidUtilities.dp(12), AndroidUtilities.dp(6));
            pill.setOnClickListener(v -> {
                if (activeFilter != idx) {
                    activeFilter = idx;
                    updateFilterStyles();
                    rebuildRows();
                }
            });
            filterViews[i] = pill;
            filterRow.addView(pill, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, 32, Gravity.CENTER_VERTICAL, 2, 0, 2, 0));
        }
        updateFilterStyles();
        filterScroll.addView(filterRow, LayoutHelper.createFrame(LayoutHelper.WRAP_CONTENT, LayoutHelper.MATCH_PARENT, Gravity.CENTER));
        barContainer.addView(filterScroll, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));
        frame.addView(barContainer, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 44, Gravity.BOTTOM, 10, 0, 10, 8));

        fragmentView = frame;
        load();
        return fragmentView;
    }

    @Override
    public void onPause() {
        super.onPause();
        stopLocalAudio();
    }

    @Override
    public void onFragmentDestroy() {
        super.onFragmentDestroy();
        stopLocalAudio();
    }

    private void updateFilterStyles() {
        if (filterViews == null) {
            return;
        }
        final int activeBg = Theme.getColor(Theme.key_featuredStickers_addButton);
        final int activeFg = Theme.getColor(Theme.key_featuredStickers_buttonText);
        final int inactiveFg = Theme.getColor(Theme.key_windowBackgroundWhiteGrayText);
        for (int i = 0; i < filterViews.length; i++) {
            final boolean active = i == activeFilter;
            filterViews[i].setTextColor(active ? activeFg : inactiveFg);
            filterViews[i].setBackground(active ? Theme.createRoundRectDrawable(AndroidUtilities.dp(16), activeBg) : null);
        }
    }

    private boolean matchesFilter(IGramTrash.Item it) {
        switch (activeFilter) {
            case FILTER_PHOTOS:
                return it.media == IGramTrash.MEDIA_PHOTO;
            case FILTER_VIDEOS:
                return it.media == IGramTrash.MEDIA_VIDEO || it.media == IGramTrash.MEDIA_ROUND || it.media == IGramTrash.MEDIA_GIF;
            case FILTER_VOICE:
                return it.media == IGramTrash.MEDIA_VOICE || it.media == IGramTrash.MEDIA_MUSIC;
            case FILTER_MESSAGES:
                return it.media == IGramTrash.MEDIA_NONE;
            default:
                return true;
        }
    }

    private void openProfile(long targetDialogId) {
        try {
            final Bundle args = new Bundle();
            if (DialogObject.isEncryptedDialog(targetDialogId)) {
                final TLRPC.EncryptedChat enc = MessagesController.getInstance(currentAccount).getEncryptedChat(DialogObject.getEncryptedChatId(targetDialogId));
                if (enc == null) {
                    return;
                }
                args.putLong("user_id", enc.user_id);
            } else if (targetDialogId > 0) {
                args.putLong("user_id", targetDialogId);
            } else if (targetDialogId < 0) {
                args.putLong("chat_id", -targetDialogId);
            } else {
                return;
            }
            presentFragment(new ProfileActivity(args));
        } catch (Throwable e) {
            FileLog.e(e);
        }
    }

    private void stopLocalAudio() {
        playingRowId = -1;
        if (localPlayer != null) {
            try {
                if (localPlayer.isPlaying()) {
                    localPlayer.stop();
                }
            } catch (Throwable ignore) {
            }
            try {
                localPlayer.release();
            } catch (Throwable ignore) {
            }
            localPlayer = null;
        }
    }

    private boolean playVoiceOrAudio(MessageObject messageObject) {
        final Row row = rowOf(messageObject);
        if (row != null && !TextUtils.isEmpty(row.item.mediaPath)) {
            final File localFile = new File(row.item.mediaPath);
            if (localFile.exists() && localFile.length() > 0) {
                if (playingRowId == row.item.rowId && localPlayer != null) {
                    stopLocalAudio();
                    return true;
                }
                stopLocalAudio();
                try {
                    final MediaPlayer mp = new MediaPlayer();
                    mp.setDataSource(localFile.getAbsolutePath());
                    mp.setOnCompletionListener(p -> stopLocalAudio());
                    mp.setOnErrorListener((p, what, extra) -> {
                        stopLocalAudio();
                        return true;
                    });
                    mp.prepare();
                    mp.start();
                    localPlayer = mp;
                    playingRowId = row.item.rowId;
                    return true;
                } catch (Throwable e) {
                    FileLog.e(e);
                    stopLocalAudio();
                }
            }
        }
        try {
            return MediaController.getInstance().playMessage(messageObject);
        } catch (Throwable e) {
            FileLog.e(e);
            return false;
        }
    }

    private void load() {
        IGramTrash.loadDialog(currentAccount, dialogId, items -> {
            allItems.clear();
            allItems.addAll(items);
            rebuildRows();
        });
    }

    private void rebuildRows() {
        rows.clear();
        int lastDay = -1;
        for (int i = 0; i < allItems.size(); i++) {
            final IGramTrash.Item it = allItems.get(i);
            if (it.message == null || !matchesFilter(it)) {
                continue;
            }
            MessageObject mo;
            try {
                mo = new MessageObject(currentAccount, it.message, true, true);
            } catch (Throwable e) {
                FileLog.e(e);
                continue;
            }
            mo.igramDeleted = true;
            mo.igramDeletedLabel = LocaleController.getString(!it.deleted ? R.string.IG_TrashTimed : it.byMe ? R.string.IG_TrashByMe : R.string.IG_TrashByThem);
            final int day = dayOf(it.date);
            if (day != lastDay) {
                lastDay = day;
                final Row header = new Row();
                header.type = TYPE_DATE;
                header.date = it.date;
                rows.add(header);
            }
            final Row row = new Row();
            row.type = TYPE_MESSAGE;
            row.item = it;
            row.messageObject = mo;
            rows.add(row);
        }
        if (adapter != null) {
            adapter.notifyDataSetChanged();
        }
        if (listView != null && !rows.isEmpty()) {
            listView.scrollToPosition(rows.size() - 1);
        }
        if (emptyView != null) {
            emptyView.setVisibility(rows.isEmpty() ? View.VISIBLE : View.GONE);
        }
    }

    private static int dayOf(int date) {
        final Calendar c = Calendar.getInstance();
        c.setTimeInMillis(date * 1000L);
        return c.get(Calendar.YEAR) * 1000 + c.get(Calendar.DAY_OF_YEAR);
    }

    private Row rowOf(MessageObject mo) {
        for (int i = 0; i < rows.size(); i++) {
            if (rows.get(i).messageObject == mo) {
                return rows.get(i);
            }
        }
        return null;
    }

    private void showOptions(MessageObject mo) {
        final Row row = rowOf(mo);
        if (row == null || getParentActivity() == null) {
            return;
        }
        final String text = mo.messageOwner.message == null ? "" : mo.messageOwner.message;
        final ArrayList<CharSequence> labels = new ArrayList<>();
        final ArrayList<Integer> actions = new ArrayList<>();
        if (!TextUtils.isEmpty(text)) {
            labels.add(LocaleController.getString(R.string.IG_TrashCopy));
            actions.add(0);
        }
        labels.add(LocaleController.getString(R.string.Forward));
        actions.add(3);
        labels.add(LocaleController.getString(R.string.IG_TrashSave));
        actions.add(1);
        labels.add(LocaleController.getString(R.string.IG_TrashDelete));
        actions.add(2);
        final AlertDialog.Builder builder = new AlertDialog.Builder(getParentActivity(), getResourceProvider());
        builder.setTitle(mo.igramDeletedLabel);
        builder.setItems(labels.toArray(new CharSequence[0]), (d, which) -> {
            if (which < 0 || which >= actions.size()) {
                return;
            }
            switch (actions.get(which)) {
                case 0:
                    AndroidUtilities.addToClipboard(text);
                    BulletinFactory.of(this).createCopyBulletin(LocaleController.getString(R.string.TextCopied)).show();
                    break;
                case 1:
                    saveToSaved(row);
                    break;
                case 3:
                    forward(row);
                    break;
                case 2:
                    IGramTrash.delete(currentAccount, row.item.rowId);
                    allItems.remove(row.item);
                    final int pos = rows.indexOf(row);
                    if (pos >= 0) {
                        rows.remove(pos);
                        // drop a date header left without messages
                        if (pos > 0 && rows.get(pos - 1).type == TYPE_DATE && (pos >= rows.size() || rows.get(pos).type == TYPE_DATE)) {
                            rows.remove(pos - 1);
                        }
                        adapter.notifyDataSetChanged();
                    }
                    emptyView.setVisibility(rows.isEmpty() ? View.VISIBLE : View.GONE);
                    break;
            }
        });
        showDialog(builder.create());
    }

    /** Forward: pick chats, then send the kept message again from my name (the original is gone from the server). */
    private void forward(Row row) {
        final Bundle args = new Bundle();
        args.putBoolean("onlySelect", true);
        args.putInt("dialogsType", DialogsActivity.DIALOGS_TYPE_FORWARD);
        args.putInt("messagesCount", 1);
        final DialogsActivity picker = new DialogsActivity(args);
        picker.setDelegate((fragment, dids, message, param, notify, scheduleDate, scheduleRepeatPeriod, topicsFragment) -> {
            if (dids != null) {
                for (int a = 0; a < dids.size(); a++) {
                    final long did = dids.get(a).dialogId;
                    if (message != null && message.length() > 0) {
                        SendMessagesHelper.getInstance(currentAccount).sendMessage(SendMessagesHelper.SendMessageParams.of(message.toString(), did));
                    }
                    sendKept(row, did, null, notify, scheduleDate);
                }
            }
            fragment.finishFragment();
            if (dids != null && !dids.isEmpty()) {
                BulletinFactory.of(this).createSimpleBulletin(R.raw.forward, LocaleController.getString(R.string.IG_TrashForwarded)).show();
            }
            return true;
        });
        presentFragment(picker);
    }

    /** Sends a kept message to a chat: media from the device copy when it exists, else its text. */
    private void sendKept(Row row, long did, String header, boolean notify, int scheduleDate) {
        final MessageObject mo = row.messageObject;
        final String body = mo.messageOwner.message == null ? "" : mo.messageOwner.message;
        final String path = row.item.mediaPath;
        try {
            if (!TextUtils.isEmpty(path) && new File(path).exists()) {
                final String caption = TextUtils.isEmpty(header) ? body : (TextUtils.isEmpty(body) ? header : header + "\n" + body);
                SendMessagesHelper.prepareSendingDocument(AccountInstance.getInstance(currentAccount), path, path, null, caption, null, did,
                        null, null, null, null, null, notify, scheduleDate, null, null, false);
            } else {
                final String media = IGramTrashActivity.mediaLabel(row.item.media);
                final String content = media.isEmpty() ? body : (body.isEmpty() ? "[" + media + "]" : "[" + media + "] " + body);
                final String text = TextUtils.isEmpty(header) ? content : header + "\n" + content;
                if (!TextUtils.isEmpty(text)) {
                    SendMessagesHelper.getInstance(currentAccount).sendMessage(SendMessagesHelper.SendMessageParams.of(text, did));
                }
            }
        } catch (Throwable e) {
            FileLog.e(e);
        }
    }

    /** Text goes out as text; kept media is uploaded again from the device copy (the original is gone from the server). */
    private void saveToSaved(Row row) {
        final long self = getUserConfig().getClientUserId();
        final MessageObject mo = row.messageObject;
        final String body = mo.messageOwner.message == null ? "" : mo.messageOwner.message;
        final String header = "🗑 " + IGramTrashActivity.nameOf(currentAccount, dialogId) + ", " + LocaleController.formatDateChat(row.item.date);
        final String path = row.item.mediaPath;
        try {
            if (!TextUtils.isEmpty(path) && new File(path).exists()) {
                final String caption = TextUtils.isEmpty(body) ? header : header + "\n" + body;
                SendMessagesHelper.prepareSendingDocument(AccountInstance.getInstance(currentAccount), path, path, null, caption, null, self,
                        null, null, null, null, null, true, 0, null, null, false);
            } else {
                final String media = IGramTrashActivity.mediaLabel(row.item.media);
                final String text = header + "\n" + (media.isEmpty() ? body : (body.isEmpty() ? "[" + media + "]" : "[" + media + "] " + body));
                SendMessagesHelper.getInstance(currentAccount).sendMessage(SendMessagesHelper.SendMessageParams.of(text, self));
            }
            BulletinFactory.of(this).createSimpleBulletin(R.raw.saved_messages, LocaleController.getString(R.string.IG_TrashSaved)).show();
        } catch (Throwable e) {
            FileLog.e(e);
        }
    }

    private void openMedia(MessageObject mo) {
        if (getParentActivity() == null || mo == null) {
            return;
        }
        try {
            if (mo.isVideo() || mo.type == MessageObject.TYPE_PHOTO || mo.isGif()) {
                PhotoViewer.getInstance().setParentActivity(this);
                PhotoViewer.getInstance().openPhoto(mo, null, 0, 0, 0, photoProvider);
            } else {
                AndroidUtilities.openForView(mo, getParentActivity(), getResourceProvider(), false);
            }
        } catch (Throwable e) {
            FileLog.e(e);
        }
    }

    private class Adapter extends RecyclerListView.SelectionAdapter {
        private final Context context;

        Adapter(Context context) {
            this.context = context;
        }

        @Override
        public boolean isEnabled(RecyclerView.ViewHolder holder) {
            return false;
        }

        @Override
        public int getItemViewType(int position) {
            return rows.get(position).type;
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            final View view;
            if (viewType == TYPE_DATE) {
                view = new ChatActionCell(context);
            } else {
                final ChatMessageCell cell = new ChatMessageCell(context, currentAccount);
                cell.setDelegate(new ChatMessageCell.ChatMessageCellDelegate() {
                    @Override
                    public boolean canPerformActions() {
                        return true;
                    }

                    @Override
                    public void didLongPress(ChatMessageCell c, float x, float y) {
                        showOptions(c.getMessageObject());
                    }

                    @Override
                    public void didPressImage(ChatMessageCell c, float x, float y, boolean fullPreview) {
                        openMedia(c.getMessageObject());
                    }

                    @Override
                    public boolean needPlayMessage(ChatMessageCell c, MessageObject messageObject, boolean muted) {
                        if (messageObject.isVoice() || messageObject.isRoundVideo() || messageObject.isMusic()) {
                            return playVoiceOrAudio(messageObject);
                        }
                        return false;
                    }

                    @Override
                    public void didPressUserAvatar(ChatMessageCell c, TLRPC.User user, float touchX, float touchY, boolean asAdmin) {
                        if (user != null) {
                            openProfile(user.id);
                        }
                    }

                    @Override
                    public void didPressUrl(ChatMessageCell c, CharacterStyle url, boolean longPress) {
                        if (url == null || getParentActivity() == null) {
                            return;
                        }
                        String urlStr = null;
                        if (url instanceof URLSpanNoUnderline) {
                            urlStr = ((URLSpanNoUnderline) url).getURL();
                        } else if (url instanceof URLSpan) {
                            urlStr = ((URLSpan) url).getURL();
                        }
                        if (TextUtils.isEmpty(urlStr)) {
                            return;
                        }
                        if (longPress) {
                            AndroidUtilities.addToClipboard(urlStr);
                            BulletinFactory.of(IGramTrashChatActivity.this).createCopyBulletin(LocaleController.getString(R.string.LinkCopied)).show();
                            return;
                        }
                        if (urlStr.startsWith("@")) {
                            MessagesController.getInstance(currentAccount).openByUserName(urlStr.substring(1), IGramTrashChatActivity.this, 1);
                        } else if (urlStr.startsWith("http://") || urlStr.startsWith("https://") || urlStr.startsWith("tg://") || urlStr.startsWith("t.me/")) {
                            Browser.openUrl(getParentActivity(), urlStr.startsWith("t.me/") ? "https://" + urlStr : urlStr);
                        } else {
                            Browser.openUrl(getParentActivity(), urlStr);
                        }
                    }
                });
                view = cell;
            }
            view.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            return new RecyclerListView.Holder(view);
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
            final Row row = rows.get(position);
            if (row.type == TYPE_DATE) {
                ((ChatActionCell) holder.itemView).setCustomDate(row.date, false, false);
                return;
            }
            final ChatMessageCell cell = (ChatMessageCell) holder.itemView;
            cell.isChat = DialogObject.isChatDialog(dialogId);
            final Row prev = position > 0 ? rows.get(position - 1) : null;
            final Row next = position + 1 < rows.size() ? rows.get(position + 1) : null;
            final MessageObject mo = row.messageObject;
            final boolean pinnedTop = prev != null && prev.type == TYPE_MESSAGE && prev.messageObject.isOutOwner() == mo.isOutOwner()
                    && prev.messageObject.getFromChatId() == mo.getFromChatId() && Math.abs(prev.messageObject.messageOwner.date - mo.messageOwner.date) <= 300;
            final boolean pinnedBottom = next != null && next.type == TYPE_MESSAGE && next.messageObject.isOutOwner() == mo.isOutOwner()
                    && next.messageObject.getFromChatId() == mo.getFromChatId() && Math.abs(next.messageObject.messageOwner.date - mo.messageOwner.date) <= 300;
            cell.setMessageObject(mo, null, pinnedBottom, pinnedTop, false);
            cell.setHighlighted(false);
        }

        @Override
        public int getItemCount() {
            return rows.size();
        }
    }
}
