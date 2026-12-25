/*
 * iGram — Trash, main screen: one row per chat that has kept (deleted / timed) messages, like the chats list.
 * Tapping a row opens IGramTrashChatActivity with that chat's kept messages. Read-only. GPL-3.0 (see LICENSE).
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
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ChatObject;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.R;
import org.telegram.messenger.UserObject;
import org.telegram.tgnet.TLObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.ActionBarMenu;
import org.telegram.ui.ActionBar.ActionBarMenuItem;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.AvatarDrawable;
import org.telegram.ui.Components.BackupImageView;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.RecyclerListView;

import java.util.ArrayList;
import java.util.Locale;

public class IGramTrashActivity extends BaseFragment {

    private static final int MENU_EMPTY = 1;
    private static final int MENU_OTHER = 2;
    private static final int MENU_SORT_NEWEST = 10;
    private static final int MENU_SORT_OLDEST = 11;
    private static final int MENU_SORT_SENT = 12;
    private static final int MENU_SORT_MOST = 13;

    private static final int FILTER_ALL = 0;
    private static final int FILTER_GROUPS = 1;
    private static final int FILTER_CONTACTS = 2;
    private static final int FILTER_BOTS = 3;
    private static final int FILTER_CHANNELS = 4;

    private static int sort = IGramTrash.SORT_NEWEST_DELETION;

    private RecyclerListView listView;
    private TextView emptyView;
    private TextView[] tabViews;
    private int filterTab = FILTER_ALL;
    private final ArrayList<IGramTrash.DialogSummary> all = new ArrayList<>();
    private final ArrayList<IGramTrash.DialogSummary> shown = new ArrayList<>();
    private final java.util.HashMap<Long, String> nameCache = new java.util.HashMap<>();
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
                } else if (id >= MENU_SORT_NEWEST && id <= MENU_SORT_MOST) {
                    sort = id - MENU_SORT_NEWEST;
                    reload();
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
        final ActionBarMenuItem other = menu.addItem(MENU_OTHER, R.drawable.ic_ab_other);
        other.addSubItem(MENU_SORT_NEWEST, R.drawable.msg_recent, LocaleController.getString(R.string.IG_TrashSortNewest));
        other.addSubItem(MENU_SORT_OLDEST, R.drawable.msg_recent, LocaleController.getString(R.string.IG_TrashSortOldest));
        other.addSubItem(MENU_SORT_SENT, R.drawable.msg_calendar2, LocaleController.getString(R.string.IG_TrashSortSent));
        other.addSubItem(MENU_SORT_MOST, R.drawable.msg_list, LocaleController.getString(R.string.IG_TrashSortMost));
        other.addSubItem(MENU_EMPTY, R.drawable.msg_delete, LocaleController.getString(R.string.IG_TrashEmptyAll));

        final FrameLayout frame = new FrameLayout(context);
        frame.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));

        final HorizontalScrollView tabsScroll = new HorizontalScrollView(context);
        tabsScroll.setHorizontalScrollBarEnabled(false);
        tabsScroll.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        final LinearLayout tabsRow = new LinearLayout(context);
        tabsRow.setOrientation(LinearLayout.HORIZONTAL);
        tabsRow.setGravity(Gravity.CENTER_VERTICAL);
        tabsRow.setPadding(AndroidUtilities.dp(12), AndroidUtilities.dp(6), AndroidUtilities.dp(12), AndroidUtilities.dp(6));
        final String[] tabLabels = {
                LocaleController.getString(R.string.FilterAllChatsShort),
                LocaleController.getString(R.string.FilterGroups),
                LocaleController.getString(R.string.FilterContacts),
                LocaleController.getString(R.string.FilterBots),
                LocaleController.getString(R.string.FilterChannels)
        };
        tabViews = new TextView[tabLabels.length];
        for (int i = 0; i < tabLabels.length; i++) {
            final int idx = i;
            final TextView tab = new TextView(context);
            tab.setText(tabLabels[i]);
            tab.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
            tab.setTypeface(AndroidUtilities.bold());
            tab.setSingleLine(true);
            tab.setGravity(Gravity.CENTER);
            tab.setPadding(AndroidUtilities.dp(14), AndroidUtilities.dp(6), AndroidUtilities.dp(14), AndroidUtilities.dp(6));
            tab.setOnClickListener(v -> {
                if (filterTab != idx) {
                    filterTab = idx;
                    updateTabStyles();
                    applyFilter();
                }
            });
            tabViews[i] = tab;
            tabsRow.addView(tab, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, 32, Gravity.CENTER_VERTICAL, 0, 0, 8, 0));
        }
        updateTabStyles();
        tabsScroll.addView(tabsRow, LayoutHelper.createFrame(LayoutHelper.WRAP_CONTENT, LayoutHelper.MATCH_PARENT));
        frame.addView(tabsScroll, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 44, Gravity.TOP));

        listView = new RecyclerListView(context);
        listView.setLayoutManager(new LinearLayoutManager(context, LinearLayoutManager.VERTICAL, false));
        listView.setHasFixedSize(true);
        listView.setItemAnimator(null);
        listView.setAdapter(adapter = new Adapter());
        listView.setOnItemClickListener((view, position) -> {
            if (position >= 0 && position < shown.size()) {
                presentFragment(new IGramTrashChatActivity(shown.get(position).dialogId));
            }
        });
        listView.setOnItemLongClickListener((view, position) -> {
            if (position >= 0 && position < shown.size()) {
                confirmDeleteDialog(shown.get(position));
                return true;
            }
            return false;
        });
        frame.addView(listView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT, Gravity.TOP, 0, 44, 0, 0));

        emptyView = new TextView(context);
        emptyView.setText(LocaleController.getString(R.string.IG_TrashEmpty));
        emptyView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText));
        emptyView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        emptyView.setGravity(Gravity.CENTER);
        emptyView.setVisibility(View.GONE);
        frame.addView(emptyView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT, Gravity.CENTER, 32, 44, 32, 0));

        fragmentView = frame;
        return fragmentView;
    }

    @Override
    public void onResume() {
        super.onResume();
        IGramTrash.markSeen(currentAccount);
        reload(); // also after coming back from a chat where messages were deleted
    }

    private void updateTabStyles() {
        if (tabViews == null) {
            return;
        }
        final int activeBg = Theme.getColor(Theme.key_featuredStickers_addButton);
        final int activeFg = Theme.getColor(Theme.key_featuredStickers_buttonText);
        final int inactiveBg = Theme.getColor(Theme.key_windowBackgroundGray);
        final int inactiveFg = Theme.getColor(Theme.key_windowBackgroundWhiteGrayText);
        for (int i = 0; i < tabViews.length; i++) {
            final boolean active = i == filterTab;
            tabViews[i].setTextColor(active ? activeFg : inactiveFg);
            tabViews[i].setBackground(Theme.createRoundRectDrawable(AndroidUtilities.dp(16), active ? activeBg : inactiveBg));
        }
    }

    private boolean matchesFilterTab(long dialogId) {
        if (filterTab == FILTER_ALL) {
            return true;
        }
        final TLObject peer = peerOf(currentAccount, dialogId);
        if (peer instanceof TLRPC.User) {
            final boolean isBot = ((TLRPC.User) peer).bot;
            return filterTab == FILTER_BOTS ? isBot : (filterTab == FILTER_CONTACTS && !isBot);
        }
        if (peer instanceof TLRPC.Chat) {
            final boolean isChannel = ChatObject.isChannelAndNotMegaGroup((TLRPC.Chat) peer);
            return filterTab == FILTER_CHANNELS ? isChannel : (filterTab == FILTER_GROUPS && !isChannel);
        }
        return filterTab == FILTER_GROUPS ? dialogId < 0 : (filterTab == FILTER_CONTACTS && dialogId > 0);
    }

    private void reload() {
        IGramTrash.loadDialogs(currentAccount, sort, list -> {
            all.clear();
            all.addAll(list);
            nameCache.clear();
            for (int i = 0; i < all.size(); i++) {
                final long id = all.get(i).dialogId;
                nameCache.put(id, nameOf(currentAccount, id));
            }
            applyFilter();
        });
    }

    private void setQuery(String q) {
        query = q == null ? "" : q.trim().toLowerCase(Locale.ROOT);
        applyFilter();
    }

    private void applyFilter() {
        shown.clear();
        final boolean hasQuery = !TextUtils.isEmpty(query);
        for (int i = 0; i < all.size(); i++) {
            final IGramTrash.DialogSummary d = all.get(i);
            if (!matchesFilterTab(d.dialogId)) {
                continue;
            }
            if (!hasQuery || (d.allText != null && d.allText.contains(query)) || chatName(d.dialogId).toLowerCase(Locale.ROOT).contains(query)) {
                shown.add(d);
            }
        }
        if (adapter != null) {
            adapter.notifyDataSetChanged();
        }
        if (emptyView != null) {
            emptyView.setVisibility(shown.isEmpty() ? View.VISIBLE : View.GONE);
        }
    }

    /** The user or chat behind a dialog id (a secret chat resolves to its user). */
    static TLObject peerOf(int account, long id) {
        final MessagesController mc = MessagesController.getInstance(account);
        try {
            if (DialogObject.isEncryptedDialog(id)) {
                final TLRPC.EncryptedChat enc = mc.getEncryptedChat(DialogObject.getEncryptedChatId(id));
                return enc != null ? mc.getUser(enc.user_id) : null;
            }
            if (id > 0) {
                return mc.getUser(id);
            }
            if (id < 0) {
                return mc.getChat(-id);
            }
        } catch (Throwable ignore) {
        }
        return null;
    }

    static String nameOf(int account, long id) {
        final TLObject peer = peerOf(account, id);
        if (peer instanceof TLRPC.User) {
            final TLRPC.User user = (TLRPC.User) peer;
            return UserObject.isUserSelf(user) ? LocaleController.getString(R.string.SavedMessages) : UserObject.getUserName(user);
        }
        if (peer instanceof TLRPC.Chat && ((TLRPC.Chat) peer).title != null) {
            return ((TLRPC.Chat) peer).title;
        }
        return LocaleController.getString(R.string.HiddenName);
    }

    private String chatName(long id) {
        final String cached = nameCache.get(id);
        if (cached != null) {
            return cached;
        }
        final String computed = nameOf(currentAccount, id);
        nameCache.put(id, computed);
        return computed;
    }

    static String mediaLabel(int media) {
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

    private String preview(IGramTrash.DialogSummary d) {
        final String media = mediaLabel(d.lastMedia);
        final String text = d.lastText == null ? "" : d.lastText.replace('\n', ' ');
        String body = media.isEmpty() ? text : (text.isEmpty() ? media : media + ", " + text);
        final String who = LocaleController.getString(d.lastTimed ? R.string.IG_TrashTimed : d.lastByMe ? R.string.IG_TrashByMe : R.string.IG_TrashByThem);
        return body.isEmpty() ? who : body;
    }

    private void confirmDeleteDialog(IGramTrash.DialogSummary d) {
        if (getParentActivity() == null) {
            return;
        }
        final AlertDialog dialog = new AlertDialog.Builder(getParentActivity(), getResourceProvider())
                .setTitle(chatName(d.dialogId))
                .setMessage(LocaleController.getString(R.string.IG_TrashDeleteChatConfirm))
                .setPositiveButton(LocaleController.getString(R.string.IG_TrashDelete), (dlg, w) -> IGramTrash.deleteDialog(currentAccount, d.dialogId, () -> {
                    all.remove(d);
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

    /** A chats-list style row: avatar, name, time, last kept message, count badge. */
    private class DialogRow extends FrameLayout {
        final BackupImageView avatar;
        final AvatarDrawable avatarDrawable = new AvatarDrawable();
        final TextView name;
        final TextView time;
        final TextView message;
        final TextView badge;

        DialogRow(Context context) {
            super(context);
            final boolean rtl = LocaleController.isRTL;
            avatar = new BackupImageView(context);
            avatar.setRoundRadius(AndroidUtilities.dp(27));
            addView(avatar, LayoutHelper.createFrame(54, 54, (rtl ? Gravity.RIGHT : Gravity.LEFT) | Gravity.CENTER_VERTICAL, rtl ? 0 : 10, 0, rtl ? 10 : 0, 0));

            name = new TextView(context);
            name.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
            name.setTypeface(AndroidUtilities.bold());
            name.setTextColor(Theme.getColor(Theme.key_chats_name));
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.END);
            name.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
            addView(name, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.TOP | (rtl ? Gravity.RIGHT : Gravity.LEFT), rtl ? 80 : 76, 10, rtl ? 76 : 80, 0));

            time = new TextView(context);
            time.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
            time.setTextColor(Theme.getColor(Theme.key_chats_date));
            time.setSingleLine(true);
            addView(time, LayoutHelper.createFrame(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.TOP | (rtl ? Gravity.LEFT : Gravity.RIGHT), 14, 12, 14, 0));

            message = new TextView(context);
            message.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
            message.setTextColor(Theme.getColor(Theme.key_chats_message));
            message.setMaxLines(2);
            message.setEllipsize(TextUtils.TruncateAt.END);
            message.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
            addView(message, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.TOP | (rtl ? Gravity.RIGHT : Gravity.LEFT), rtl ? 56 : 76, 34, rtl ? 76 : 56, 0));

            badge = new TextView(context);
            badge.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
            badge.setTypeface(AndroidUtilities.bold());
            badge.setTextColor(Theme.getColor(Theme.key_chats_unreadCounterText));
            badge.setGravity(Gravity.CENTER);
            badge.setMinWidth(AndroidUtilities.dp(23));
            badge.setPadding(AndroidUtilities.dp(7), 0, AndroidUtilities.dp(7), 0);
            badge.setBackground(Theme.createRoundRectDrawable(AndroidUtilities.dp(11.5f), Theme.getColor(Theme.key_chats_unreadCounter)));
            addView(badge, LayoutHelper.createFrame(LayoutHelper.WRAP_CONTENT, 23, Gravity.TOP | (rtl ? Gravity.LEFT : Gravity.RIGHT), 14, 40, 14, 0));
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(AndroidUtilities.dp(76), MeasureSpec.EXACTLY));
        }

        void bind(IGramTrash.DialogSummary d) {
            final TLObject peer = peerOf(currentAccount, d.dialogId);
            if (peer instanceof TLRPC.User) {
                avatarDrawable.setInfo(currentAccount, (TLRPC.User) peer);
            } else if (peer instanceof TLRPC.Chat) {
                avatarDrawable.setInfo(currentAccount, (TLRPC.Chat) peer);
            } else {
                avatarDrawable.setInfo(d.dialogId, chatName(d.dialogId), null);
            }
            avatar.setForUserOrChat(peer, avatarDrawable);
            name.setText(chatName(d.dialogId));
            final int stamp = sort == IGramTrash.SORT_SENT_DATE ? d.lastSentDate : sort == IGramTrash.SORT_OLDEST_DELETION ? d.firstDeletedAt : d.lastDeletedAt;
            time.setText(LocaleController.stringForMessageListDate(stamp));
            message.setText(preview(d));
            badge.setText(String.valueOf(d.count));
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
            final DialogRow row = new DialogRow(parent.getContext());
            row.setBackground(Theme.getSelectorDrawable(false));
            row.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            return new RecyclerListView.Holder(row);
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
            if (position >= 0 && position < shown.size()) {
                ((DialogRow) holder.itemView).bind(shown.get(position));
            }
        }

        @Override
        public int getItemCount() {
            return shown.size();
        }
    }
}
