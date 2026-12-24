/*
 * iGram — Trash, one chat: that chat's kept messages in order, drawn with Telegram's own ChatMessageCell on the chat
 * wallpaper. Read-only (no input field). Photos, videos, voice and round videos play from the copy kept on the
 * device; timed / view-once media is shown without its timer. Long-press: copy, save to Saved Messages, delete.
 * GPL-3.0 (see LICENSE).
 */
package ply.igram.trash;

import android.content.Context;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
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
import org.telegram.messenger.R;
import org.telegram.messenger.SendMessagesHelper;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.ChatActionCell;
import org.telegram.ui.Cells.ChatMessageCell;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.Components.SizeNotifierFrameLayout;
import org.telegram.ui.DialogsActivity;
import org.telegram.ui.PhotoViewer;

import java.io.File;
import java.util.ArrayList;
import java.util.Calendar;

public class IGramTrashChatActivity extends BaseFragment {

    private static final int TYPE_MESSAGE = 0;
    private static final int TYPE_DATE = 1;

    private final long dialogId;
    private final ArrayList<Row> rows = new ArrayList<>();
    private RecyclerListView listView;
    private TextView emptyView;
    private Adapter adapter;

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
        actionBar.setAllowOverlayTitle(true);
        actionBar.setTitle(IGramTrashActivity.nameOf(currentAccount, dialogId));
        actionBar.setSubtitle(LocaleController.getString(R.string.IG_TrashOpen));
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override
            public void onItemClick(int id) {
                if (id == -1) {
                    finishFragment();
                }
            }
        });

        final SizeNotifierFrameLayout frame = new SizeNotifierFrameLayout(context);
        frame.setBackgroundImage(Theme.getCachedWallpaper(), Theme.isWallpaperMotion());

        listView = new RecyclerListView(context);
        final LinearLayoutManager layoutManager = new LinearLayoutManager(context, LinearLayoutManager.VERTICAL, false);
        layoutManager.setStackFromEnd(true);
        listView.setLayoutManager(layoutManager);
        listView.setVerticalScrollBarEnabled(true);
        listView.setClipToPadding(false);
        listView.setPadding(0, AndroidUtilities.dp(4), 0, AndroidUtilities.dp(8));
        listView.setAdapter(adapter = new Adapter(context));
        frame.addView(listView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));

        emptyView = new TextView(context);
        emptyView.setText(LocaleController.getString(R.string.IG_TrashEmpty));
        emptyView.setTextColor(Theme.getColor(Theme.key_chat_serviceText));
        emptyView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
        emptyView.setGravity(Gravity.CENTER);
        emptyView.setVisibility(View.GONE);
        frame.addView(emptyView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT, Gravity.CENTER, 32, 0, 32, 0));

        fragmentView = frame;
        load();
        return fragmentView;
    }

    private void load() {
        IGramTrash.loadDialog(currentAccount, dialogId, items -> {
            rows.clear();
            int lastDay = -1;
            for (int i = 0; i < items.size(); i++) {
                final IGramTrash.Item it = items.get(i);
                if (it.message == null) {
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
        });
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
                            return MediaController.getInstance().playMessage(messageObject);
                        }
                        return false;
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
