/*
 * iGram — Trash screen: messages deleted in chats, kept on this device. Read-only. GPL-3.0 (see LICENSE).
 */
package ply.igram.trash;

import android.content.Context;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.R;
import org.telegram.messenger.SendMessagesHelper;
import org.telegram.messenger.UserObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.ActionBarMenu;
import org.telegram.ui.ActionBar.ActionBarMenuItem;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.RecyclerListView;

import java.util.ArrayList;
import java.util.Locale;

public class IGramTrashActivity extends BaseFragment {

    private static final int MENU_EMPTY = 1;

    private RecyclerListView listView;
    private TextView emptyView;
    private final ArrayList<IGramTrash.Item> all = new ArrayList<>();
    private final ArrayList<IGramTrash.Item> shown = new ArrayList<>();
    private String query = "";
    private Adapter adapter;

    @Override
    public View createView(Context context) {
        actionBar.setBackButtonImage(R.drawable.ic_ab_back);
        actionBar.setAllowOverlayTitle(true);
        actionBar.setTitle(LocaleController.getString(R.string.IG_TrashOpen));
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override
            public void onItemClick(int id) {
                if (id == -1) {
                    finishFragment();
                } else if (id == MENU_EMPTY) {
                    confirmEmpty();
                }
            }
        });
        final ActionBarMenu menu = actionBar.createMenu();
        final ActionBarMenuItem searchItem = menu.addItem(0, R.drawable.outline_header_search).setIsSearchField(true).setActionBarMenuItemSearchListener(new ActionBarMenuItem.ActionBarMenuItemSearchListener() {
            @Override
            public void onSearchCollapse() {
                setQuery("");
            }

            @Override
            public void onTextChanged(EditText editText) {
                setQuery(editText.getText().toString());
            }
        });
        searchItem.setSearchFieldHint(LocaleController.getString(R.string.Search));
        menu.addItem(MENU_EMPTY, R.drawable.msg_delete).setContentDescription(LocaleController.getString(R.string.IG_TrashEmptyAll));

        final FrameLayout frame = new FrameLayout(context);
        frame.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundGray));

        listView = new RecyclerListView(context);
        listView.setLayoutManager(new LinearLayoutManager(context, LinearLayoutManager.VERTICAL, false));
        listView.setAdapter(adapter = new Adapter());
        listView.setOnItemClickListener((view, position) -> {
            if (position >= 0 && position < shown.size()) {
                openItem(shown.get(position));
            }
        });
        frame.addView(listView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));

        emptyView = new TextView(context);
        emptyView.setText(LocaleController.getString(R.string.IG_TrashEmpty));
        emptyView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText));
        emptyView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        emptyView.setGravity(Gravity.CENTER);
        emptyView.setVisibility(View.GONE);
        frame.addView(emptyView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT, Gravity.CENTER, 32, 0, 32, 0));

        fragmentView = frame;
        reload();
        return fragmentView;
    }

    private void reload() {
        IGramTrash.load(currentAccount, list -> {
            all.clear();
            all.addAll(list);
            applyFilter();
        });
    }

    private void setQuery(String q) {
        query = q == null ? "" : q.trim().toLowerCase(Locale.ROOT);
        applyFilter();
    }

    private void applyFilter() {
        shown.clear();
        if (TextUtils.isEmpty(query)) {
            shown.addAll(all);
        } else {
            for (int i = 0; i < all.size(); i++) {
                final IGramTrash.Item it = all.get(i);
                if (it.text != null && it.text.toLowerCase(Locale.ROOT).contains(query) || chatName(it.dialogId).toLowerCase(Locale.ROOT).contains(query)) {
                    shown.add(it);
                }
            }
        }
        if (adapter != null) {
            adapter.notifyDataSetChanged();
        }
        if (emptyView != null) {
            emptyView.setVisibility(shown.isEmpty() ? View.VISIBLE : View.GONE);
        }
    }

    private String chatName(long id) {
        final MessagesController mc = getMessagesController();
        if (id > 0) {
            final TLRPC.User user = mc.getUser(id);
            if (user != null) {
                return UserObject.isUserSelf(user) ? LocaleController.getString(R.string.SavedMessages) : UserObject.getUserName(user);
            }
        } else if (id < 0) {
            final TLRPC.Chat chat = mc.getChat(-id);
            if (chat != null && chat.title != null) {
                return chat.title;
            }
        }
        return "";
    }

    private String mediaLabel(int media) {
        switch (media) {
            case IGramTrash.MEDIA_PHOTO: return LocaleController.getString(R.string.AttachPhoto);
            case IGramTrash.MEDIA_VIDEO: return LocaleController.getString(R.string.AttachVideo);
            case IGramTrash.MEDIA_VOICE: return LocaleController.getString(R.string.AttachAudio);
            case IGramTrash.MEDIA_ROUND: return LocaleController.getString(R.string.AttachRound);
            case IGramTrash.MEDIA_STICKER: return LocaleController.getString(R.string.AttachSticker);
            case IGramTrash.MEDIA_GIF: return LocaleController.getString(R.string.AttachGif);
            case IGramTrash.MEDIA_MUSIC: return LocaleController.getString(R.string.AttachMusic);
            case IGramTrash.MEDIA_FILE: return LocaleController.getString(R.string.AttachDocument);
            case IGramTrash.MEDIA_OTHER: return LocaleController.getString(R.string.IG_TrashMedia);
        }
        return "";
    }

    private String bodyText(IGramTrash.Item it) {
        final String media = mediaLabel(it.media);
        final String text = it.text == null ? "" : it.text;
        if (media.isEmpty()) {
            return text;
        }
        return text.isEmpty() ? "[" + media + "]" : "[" + media + "] " + text;
    }

    private String header(IGramTrash.Item it) {
        String name = chatName(it.dialogId);
        if (it.dialogId < 0 && it.fromId != 0 && it.fromId != it.dialogId) {
            final String from = chatName(it.fromId);
            if (!from.isEmpty()) {
                name = name + " · " + from;
            }
        }
        return name;
    }

    private void openItem(IGramTrash.Item it) {
        if (getParentActivity() == null) {
            return;
        }
        final String body = bodyText(it);
        new AlertDialog.Builder(getParentActivity(), getResourceProvider())
                .setTitle(header(it))
                .setMessage(body + "\n\n" + LocaleController.getString(R.string.IG_TrashRestoreNote))
                .setPositiveButton(LocaleController.getString(R.string.IG_TrashCopy), (d, w) -> {
                    AndroidUtilities.addToClipboard(body);
                    BulletinFactory.of(this).createCopyBulletin(LocaleController.getString(R.string.TextCopied)).show();
                })
                .setNegativeButton(LocaleController.getString(R.string.IG_TrashSave), (d, w) -> {
                    final long self = getUserConfig().getClientUserId();
                    final String saved = "🗑 " + header(it) + ", " + LocaleController.formatDateChat(it.date) + "\n" + body;
                    SendMessagesHelper.getInstance(currentAccount).sendMessage(SendMessagesHelper.SendMessageParams.of(saved, self));
                    BulletinFactory.of(this).createSimpleBulletin(R.raw.saved_messages, LocaleController.getString(R.string.IG_TrashSaved)).show();
                })
                .setNeutralButton(LocaleController.getString(R.string.IG_TrashDelete), (d, w) -> {
                    IGramTrash.delete(currentAccount, it.rowId);
                    all.remove(it);
                    applyFilter();
                })
                .show();
    }

    private void confirmEmpty() {
        if (getParentActivity() == null) {
            return;
        }
        final AlertDialog dialog = new AlertDialog.Builder(getParentActivity(), getResourceProvider())
                .setTitle(LocaleController.getString(R.string.IG_TrashEmptyAll))
                .setMessage(LocaleController.getString(R.string.IG_TrashEmptyConfirm))
                .setPositiveButton(LocaleController.getString(R.string.Delete), (d, w) -> IGramTrash.clear(currentAccount, () -> {
                    all.clear();
                    applyFilter();
                }))
                .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
                .create();
        showDialog(dialog);
        final View button = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        if (button instanceof TextView) {
            ((TextView) button).setTextColor(Theme.getColor(Theme.key_text_RedBold));
        }
    }

    private class Cell extends LinearLayout {
        final TextView title;
        final TextView meta;
        final TextView body;

        Cell(Context context) {
            super(context);
            setOrientation(VERTICAL);
            setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
            setPadding(AndroidUtilities.dp(16), AndroidUtilities.dp(10), AndroidUtilities.dp(16), AndroidUtilities.dp(10));
            final int gravity = LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT;
            title = new TextView(context);
            title.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
            title.setTypeface(AndroidUtilities.bold());
            title.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
            title.setSingleLine(true);
            title.setEllipsize(TextUtils.TruncateAt.END);
            title.setGravity(gravity);
            addView(title, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
            meta = new TextView(context);
            meta.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
            meta.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText));
            meta.setSingleLine(true);
            meta.setGravity(gravity);
            addView(meta, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 2, 0, 0));
            body = new TextView(context);
            body.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
            body.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
            body.setMaxLines(3);
            body.setEllipsize(TextUtils.TruncateAt.END);
            body.setGravity(gravity);
            addView(body, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 4, 0, 0));
        }

        void bind(IGramTrash.Item it) {
            title.setText(header(it));
            meta.setText(LocaleController.formatDateChat(it.date) + " · " + LocaleController.getString(it.byMe ? R.string.IG_TrashByMe : R.string.IG_TrashByThem));
            body.setText(bodyText(it));
        }
    }

    private class Adapter extends RecyclerListView.SelectionAdapter {
        @Override
        public boolean isEnabled(RecyclerView.ViewHolder holder) {
            return true;
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            final Cell cell = new Cell(parent.getContext());
            cell.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            return new RecyclerListView.Holder(cell);
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
            if (position >= 0 && position < shown.size()) {
                ((Cell) holder.itemView).bind(shown.get(position));
            }
        }

        @Override
        public int getItemCount() {
            return shown.size();
        }
    }
}
