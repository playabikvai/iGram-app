/*
 * iGram — Edit history: earlier versions of edited messages, kept on this device. GPL-3.0 (see LICENSE).
 *
 * Capture: MessagesController calls beforeEdits() for every batch of updateEditMessage / updateEditChannelMessage
 * right before it hands the edited messages to MessagesStorage.putMessages. The read of the stored (old) row is
 * posted to the storage queue first, so it runs before putMessages overwrites the row (the queue is FIFO); the old
 * text is then written on the Trash queue into the "edits" table of the same per-account database
 * (igram_trash_<account>.db). Capped per message and in total; nothing is sent to the server.
 * Only versions that were on this device can be kept: an edit of a message that was never loaded has no old text.
 *
 * UI: tapping the "edited" time label of a message opens show(): every saved version, oldest first, then the current one.
 * TODO(wt-glass): swap the AlertDialog for GlassAlert / GlassSheet once the Liquidum components land.
 */
package ply.igram.trash;

import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Typeface;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.StyleSpan;

import org.telegram.SQLite.SQLiteCursor;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesStorage;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.NativeByteBuffer;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;

import java.util.ArrayList;
import java.util.Locale;

public final class IGramEditHistory {

    private static final int MAX_VERSIONS_PER_MESSAGE = 30;
    private static final int MAX_ROWS = 20000;
    private static final int MAX_TEXT = 8192;

    private static final boolean[] tableReady = new boolean[UserConfig.MAX_ACCOUNT_COUNT];
    private static final boolean[] trimmed = new boolean[UserConfig.MAX_ACCOUNT_COUNT];

    private IGramEditHistory() {
    }

    // ---- settings ---------------------------------------------------------------------------------

    private static SharedPreferences prefs() {
        return ApplicationLoader.applicationContext.getSharedPreferences("igram_features", Context.MODE_PRIVATE);
    }

    public static boolean isEnabled() {
        try {
            return prefs().getBoolean("edit_history", true);
        } catch (Throwable e) {
            return false;
        }
    }

    public static void setEnabled(boolean value) {
        prefs().edit().putBoolean("edit_history", value).apply();
    }

    // ---- capture ----------------------------------------------------------------------------------

    /**
     * MessagesController.processUpdateArray, before putMessages(edited). Any thread. dialogId is the batch key
     * (message.dialog_id), which is the uid of the rows in messages_v2.
     */
    public static void beforeEdits(MessagesStorage storage, int account, long dialogId, ArrayList<MessageObject> edited) {
        if (storage == null || edited == null || edited.isEmpty() || dialogId == 0 || DialogObject.isEncryptedDialog(dialogId)
                || account < 0 || account >= UserConfig.MAX_ACCOUNT_COUNT || !isEnabled()) {
            return;
        }
        final int n = edited.size();
        final int[] mids = new int[n];
        final String[] newTexts = new String[n];
        int count = 0;
        for (int i = 0; i < n; i++) {
            final MessageObject mo = edited.get(i);
            if (mo == null || mo.messageOwner == null || mo.messageOwner.id <= 0) {
                continue;
            }
            mids[count] = mo.messageOwner.id;
            newTexts[count] = mo.messageOwner.message != null ? mo.messageOwner.message : "";
            count++;
        }
        if (count == 0) {
            return;
        }
        final int total = count;
        // FIFO: this read runs before the putMessages runnable posted right after it
        storage.getStorageQueue().postRunnable(() -> readOld(storage, account, dialogId, mids, newTexts, total));
    }

    private static final class Pending {
        int mid;
        int versionDate;
        String text;
    }

    private static void readOld(MessagesStorage storage, int account, long dialogId, int[] mids, String[] newTexts, int count) {
        final ArrayList<Pending> pending = new ArrayList<>();
        SQLiteCursor cursor = null;
        try {
            final StringBuilder ids = new StringBuilder();
            for (int i = 0; i < count; i++) {
                if (i > 0) ids.append(',');
                ids.append(mids[i]);
            }
            final long self = UserConfig.getInstance(account).getClientUserId();
            cursor = storage.getDatabase().queryFinalized(String.format(Locale.US, "SELECT mid, data FROM messages_v2 WHERE uid = %d AND mid IN(%s)", dialogId, ids));
            while (cursor.next()) {
                final int mid = cursor.intValue(0);
                final NativeByteBuffer data = cursor.byteBufferValue(1);
                if (data == null) {
                    continue;
                }
                TLRPC.Message old = null;
                try {
                    old = TLRPC.Message.TLdeserialize(data, data.readInt32(false), false);
                } catch (Throwable ignore) {
                }
                data.reuse();
                if (old == null || old instanceof TLRPC.TL_messageService || old instanceof TLRPC.TL_messageEmpty) {
                    continue;
                }
                final String oldText = old.message != null ? old.message : "";
                String newText = null;
                for (int i = 0; i < count; i++) {
                    if (mids[i] == mid) {
                        newText = newTexts[i];
                        break;
                    }
                }
                if (newText == null || TextUtils.equals(oldText, newText)) {
                    continue; // reactions, buttons, media refresh: the text did not change
                }
                final Pending p = new Pending();
                p.mid = mid;
                p.versionDate = old.edit_date != 0 ? old.edit_date : old.date;
                p.text = oldText.length() > MAX_TEXT ? oldText.substring(0, MAX_TEXT) : oldText;
                pending.add(p);
            }
        } catch (Throwable e) {
            FileLog.e(e);
        } finally {
            if (cursor != null) {
                cursor.dispose();
            }
        }
        if (pending.isEmpty()) {
            return;
        }
        final int savedAt = (int) (System.currentTimeMillis() / 1000);
        IGramTrash.queue.postRunnable(() -> write(account, dialogId, pending, savedAt));
    }

    private static SQLiteDatabase table(int account) {
        final SQLiteDatabase db = IGramTrash.db(account);
        if (db == null) {
            return null;
        }
        if (!tableReady[account]) {
            try {
                db.execSQL("CREATE TABLE IF NOT EXISTS edits (id INTEGER PRIMARY KEY AUTOINCREMENT, dialog_id INTEGER, mid INTEGER, version_date INTEGER, saved_at INTEGER, text TEXT, UNIQUE(dialog_id, mid, version_date, text))");
                db.execSQL("CREATE INDEX IF NOT EXISTS edits_msg ON edits(dialog_id, mid)");
                tableReady[account] = true;
            } catch (Throwable e) {
                FileLog.e(e);
                return null;
            }
        }
        return db;
    }

    private static void write(int account, long dialogId, ArrayList<Pending> pending, int savedAt) {
        final SQLiteDatabase db = table(account);
        if (db == null) {
            return;
        }
        try {
            db.beginTransaction();
            for (int i = 0; i < pending.size(); i++) {
                final Pending p = pending.get(i);
                final ContentValues cv = new ContentValues();
                cv.put("dialog_id", dialogId);
                cv.put("mid", p.mid);
                cv.put("version_date", p.versionDate);
                cv.put("saved_at", savedAt);
                cv.put("text", p.text);
                db.insertWithOnConflict("edits", null, cv, SQLiteDatabase.CONFLICT_IGNORE);
                final String d = String.valueOf(dialogId);
                final String m = String.valueOf(p.mid);
                db.execSQL("DELETE FROM edits WHERE dialog_id = ? AND mid = ? AND id NOT IN (SELECT id FROM edits WHERE dialog_id = ? AND mid = ? ORDER BY id DESC LIMIT " + MAX_VERSIONS_PER_MESSAGE + ")",
                        new Object[]{d, m, d, m});
            }
            db.setTransactionSuccessful();
        } catch (Throwable e) {
            FileLog.e(e);
        } finally {
            try {
                db.endTransaction();
            } catch (Throwable ignore) {
            }
        }
        if (!trimmed[account]) {
            trimmed[account] = true;
            try {
                db.execSQL("DELETE FROM edits WHERE id NOT IN (SELECT id FROM edits ORDER BY id DESC LIMIT " + MAX_ROWS + ")");
            } catch (Throwable e) {
                FileLog.e(e);
            }
        }
    }

    // ---- read -------------------------------------------------------------------------------------

    public static final class Version {
        public int date;
        public String text;
    }

    /** Saved earlier versions of one message, oldest first. Callback on the UI thread. */
    public static void load(int account, long dialogId, int mid, IGramTrash.Callback<ArrayList<Version>> callback) {
        IGramTrash.queue.postRunnable(() -> {
            final ArrayList<Version> list = new ArrayList<>();
            final SQLiteDatabase db = table(account);
            if (db != null) {
                Cursor c = null;
                try {
                    c = db.rawQuery("SELECT version_date, text FROM edits WHERE dialog_id = ? AND mid = ? ORDER BY version_date ASC, id ASC",
                            new String[]{String.valueOf(dialogId), String.valueOf(mid)});
                    while (c.moveToNext()) {
                        final Version v = new Version();
                        v.date = c.getInt(0);
                        v.text = c.getString(1);
                        list.add(v);
                    }
                } catch (Throwable e) {
                    FileLog.e(e);
                } finally {
                    if (c != null) {
                        c.close();
                    }
                }
            }
            AndroidUtilities.runOnUIThread(() -> callback.run(list));
        });
    }

    /** Deletes the saved versions of one dialog (used when its Trash is emptied). */
    public static void deleteDialog(int account, long dialogId) {
        IGramTrash.queue.postRunnable(() -> {
            final SQLiteDatabase db = table(account);
            if (db == null) {
                return;
            }
            try {
                db.delete("edits", "dialog_id = ?", new String[]{String.valueOf(dialogId)});
            } catch (Throwable e) {
                FileLog.e(e);
            }
        });
    }

    // ---- UI ---------------------------------------------------------------------------------------

    /** True when a tap on the "edited" label of this message should open its history. */
    public static boolean canShow(MessageObject mo) {
        return mo != null && mo.isEdited() && mo.getId() > 0 && !mo.isSponsored() && isEnabled();
    }

    public static void show(BaseFragment fragment, MessageObject mo) {
        if (fragment == null || mo == null || mo.messageOwner == null) {
            return;
        }
        final int account = fragment.getCurrentAccount();
        final long dialogId = mo.getDialogId();
        final int mid = mo.getId();
        final String current = mo.messageOwner.message != null ? mo.messageOwner.message : "";
        final int currentDate = mo.messageOwner.edit_date != 0 ? mo.messageOwner.edit_date : mo.messageOwner.date;
        load(account, dialogId, mid, versions -> {
            if (fragment.getParentActivity() == null) {
                return;
            }
            final SpannableStringBuilder sb = new SpannableStringBuilder();
            if (versions.isEmpty()) {
                sb.append(LocaleController.getString(R.string.IG_EditHistoryNone));
            } else {
                for (int i = 0; i < versions.size(); i++) {
                    final Version v = versions.get(i);
                    final String label = i == 0
                            ? LocaleController.getString(R.string.IG_EditHistoryOriginal)
                            : LocaleController.formatString(R.string.IG_EditHistoryVersion, i + 1);
                    appendVersion(sb, label, v.date, v.text);
                }
                appendVersion(sb, LocaleController.getString(R.string.IG_EditHistoryCurrent), currentDate, current);
            }
            // TODO(wt-glass): GlassAlert
            final AlertDialog.Builder builder = new AlertDialog.Builder(fragment.getParentActivity(), fragment.getResourceProvider());
            builder.setTitle(LocaleController.getString(R.string.IG_EditHistory));
            builder.setMessage(sb);
            if (!versions.isEmpty()) {
                builder.setNegativeButton(LocaleController.getString(R.string.Copy), (d, w) -> {
                    AndroidUtilities.addToClipboard(sb.toString());
                });
            }
            builder.setPositiveButton(LocaleController.getString(R.string.OK), null);
            fragment.showDialog(builder.create());
        });
    }

    private static void appendVersion(SpannableStringBuilder sb, String label, int date, String text) {
        if (sb.length() > 0) {
            sb.append("\n\n");
        }
        final int start = sb.length();
        sb.append(label);
        if (date > 0) {
            sb.append(" · ").append(LocaleController.formatDateTime(date, true));
        }
        sb.setSpan(new StyleSpan(Typeface.BOLD), start, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        sb.append('\n');
        sb.append(TextUtils.isEmpty(text) ? LocaleController.getString(R.string.IG_EditHistoryEmptyText) : text);
    }
}
