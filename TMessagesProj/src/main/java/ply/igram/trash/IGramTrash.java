/*
 * iGram — Trash: messages deleted by the other side (or by you) are kept on this device. GPL-3.0 (see LICENSE).
 *
 * Capture: MessagesStorage.markMessagesAsDeletedInternal calls capture() right before Telegram deletes rows from
 * messages_v2. The rows are read there (that thread already works on the database) and written to a separate
 * per-account SQLite file (igram_trash_<account>.db) on a background queue. Nothing is ever sent to the server.
 */
package ply.igram.trash;

import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.text.TextUtils;

import org.telegram.SQLite.SQLiteCursor;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.DispatchQueue;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesStorage;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.NativeByteBuffer;
import org.telegram.tgnet.SerializedData;
import org.telegram.tgnet.TLRPC;

import java.io.File;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.Locale;

public final class IGramTrash {

    public static final String ENABLED = "enabled";
    public static final String MINE = "mine";
    public static final String GROUPS = "groups";
    public static final int DEFAULT_DAYS = 30;
    public static final int[] DAYS_OPTIONS = {1, 3, 7, 14, 30, 60, 90, 180, 365};
    private static final int MAX_ROWS = 10000;

    public static final int MEDIA_NONE = 0;
    public static final int MEDIA_PHOTO = 1;
    public static final int MEDIA_VIDEO = 2;
    public static final int MEDIA_VOICE = 3;
    public static final int MEDIA_ROUND = 4;
    public static final int MEDIA_STICKER = 5;
    public static final int MEDIA_GIF = 6;
    public static final int MEDIA_MUSIC = 7;
    public static final int MEDIA_FILE = 8;
    public static final int MEDIA_OTHER = 9;

    private static final DispatchQueue queue = new DispatchQueue("iGramTrash");
    private static final SQLiteDatabase[] dbs = new SQLiteDatabase[UserConfig.MAX_ACCOUNT_COUNT];
    private static final boolean[] cleaned = new boolean[UserConfig.MAX_ACCOUNT_COUNT];
    private static final LinkedHashSet<String> mine = new LinkedHashSet<>();

    private IGramTrash() {
    }

    // ---- settings ---------------------------------------------------------------------------------

    private static SharedPreferences prefs() {
        return ApplicationLoader.applicationContext.getSharedPreferences("igram_trash", Context.MODE_PRIVATE);
    }

    public static boolean get(int account, String option) {
        try {
            return prefs().getBoolean(option + "_" + account, true);
        } catch (Throwable e) {
            return false;
        }
    }

    public static void set(int account, String option, boolean value) {
        prefs().edit().putBoolean(option + "_" + account, value).apply();
    }

    public static int getDays(int account) {
        try {
            return prefs().getInt("days_" + account, DEFAULT_DAYS);
        } catch (Throwable e) {
            return DEFAULT_DAYS;
        }
    }

    public static void setDays(int account, int days) {
        prefs().edit().putInt("days_" + account, days).apply();
        queue.postRunnable(() -> clean(account));
    }

    // ---- who deleted ------------------------------------------------------------------------------

    /** MessagesController.deleteMessages: these ids are being deleted by the user. */
    public static void noteMine(int account, long dialogId, ArrayList<Integer> ids) {
        if (ids == null || ids.isEmpty()) {
            return;
        }
        synchronized (mine) {
            for (int i = 0; i < ids.size(); i++) {
                final Integer mid = ids.get(i);
                if (mid == null) continue;
                mine.add(account + "_" + dialogId + "_" + mid);
                mine.add(account + "_0_" + mid);
            }
            while (mine.size() > 4000) {
                final Iterator<String> it = mine.iterator();
                it.next();
                it.remove();
            }
        }
    }

    private static boolean takeMine(int account, long dialogId, long uid, int mid) {
        synchronized (mine) {
            final boolean a = mine.remove(account + "_" + dialogId + "_" + mid);
            final boolean b = mine.remove(account + "_" + uid + "_" + mid);
            final boolean c = mine.remove(account + "_0_" + mid);
            return a || b || c;
        }
    }

    // ---- capture ----------------------------------------------------------------------------------

    private static final class Row {
        long dialogId, fromId;
        int mid, date, mediaType;
        boolean byMe;
        String text;
        byte[] data;
    }

    /**
     * Called from MessagesStorage before regular (not scheduled / quick reply / business) messages are deleted.
     * dialogId is 0 for private chats and basic groups (the server sends only ids then).
     */
    public static void capture(MessagesStorage storage, int account, long dialogId, ArrayList<Integer> messages) {
        if (messages == null || messages.isEmpty() || storage == null || !get(account, ENABLED)) {
            return;
        }
        final boolean keepMine = get(account, MINE);
        final boolean keepGroups = get(account, GROUPS);
        final long self = UserConfig.getInstance(account).getClientUserId();
        final ArrayList<Row> rows = new ArrayList<>();
        SQLiteCursor cursor = null;
        try {
            final String ids = TextUtils.join(",", messages);
            final String sql = dialogId != 0
                    ? String.format(Locale.US, "SELECT uid, data, mid, date FROM messages_v2 WHERE mid IN(%s) AND uid = %d", ids, dialogId)
                    : String.format(Locale.US, "SELECT uid, data, mid, date FROM messages_v2 WHERE mid IN(%s) AND is_channel = 0", ids);
            cursor = storage.getDatabase().queryFinalized(sql);
            while (cursor.next()) {
                final long uid = cursor.longValue(0);
                final int mid = cursor.intValue(2);
                if (mid <= 0 || DialogObject.isEncryptedDialog(uid)) {
                    continue;
                }
                if (!keepGroups && uid < 0) {
                    continue;
                }
                final boolean byMe = takeMine(account, dialogId, uid, mid);
                if (byMe && !keepMine) {
                    continue;
                }
                final NativeByteBuffer data = cursor.byteBufferValue(1);
                if (data == null) {
                    continue;
                }
                TLRPC.Message message = null;
                try {
                    message = TLRPC.Message.TLdeserialize(data, data.readInt32(false), false);
                    if (message != null) {
                        message.readAttachPath(data, self);
                    }
                } catch (Throwable ignore) {
                }
                data.reuse();
                if (message == null || message instanceof TLRPC.TL_messageService || message instanceof TLRPC.TL_messageEmpty) {
                    continue;
                }
                if (message.ttl_period > 0 || message.ttl > 0 || (message.media != null && message.media.ttl_seconds > 0)) {
                    continue; // self-destructing / auto-delete messages are respected and never kept
                }
                final Row row = new Row();
                row.dialogId = uid;
                row.mid = mid;
                row.date = cursor.intValue(3);
                row.byMe = byMe;
                row.fromId = message.from_id != null ? DialogObject.getPeerDialogId(message.from_id) : uid;
                row.text = message.message != null ? message.message : "";
                row.mediaType = mediaType(message);
                try {
                    final SerializedData sd = new SerializedData(message.getObjectSize());
                    message.serializeToStream(sd);
                    row.data = sd.toByteArray();
                    sd.cleanup();
                } catch (Throwable ignore) {
                }
                rows.add(row);
            }
        } catch (Throwable e) {
            FileLog.e(e);
        } finally {
            if (cursor != null) {
                cursor.dispose();
            }
        }
        if (rows.isEmpty()) {
            return;
        }
        final int deletedAt = (int) (System.currentTimeMillis() / 1000);
        queue.postRunnable(() -> {
            final SQLiteDatabase db = db(account);
            if (db == null) {
                return;
            }
            try {
                db.beginTransaction();
                for (int i = 0; i < rows.size(); i++) {
                    final Row r = rows.get(i);
                    final ContentValues cv = new ContentValues();
                    cv.put("dialog_id", r.dialogId);
                    cv.put("mid", r.mid);
                    cv.put("from_id", r.fromId);
                    cv.put("date", r.date);
                    cv.put("deleted_at", deletedAt);
                    cv.put("by_me", r.byMe ? 1 : 0);
                    cv.put("text", r.text);
                    cv.put("media", r.mediaType);
                    if (r.data != null) {
                        cv.put("data", r.data);
                    }
                    db.insertWithOnConflict("trash", null, cv, SQLiteDatabase.CONFLICT_IGNORE);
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
            if (!cleaned[account]) {
                cleaned[account] = true;
                clean(account);
            }
        });
    }

    private static int mediaType(TLRPC.Message m) {
        if (m.media == null || m.media instanceof TLRPC.TL_messageMediaEmpty || m.media instanceof TLRPC.TL_messageMediaWebPage) {
            return MEDIA_NONE;
        }
        try {
            if (m.media instanceof TLRPC.TL_messageMediaPhoto) return MEDIA_PHOTO;
            if (MessageObject.isRoundVideoMessage(m)) return MEDIA_ROUND;
            if (MessageObject.isVoiceMessage(m)) return MEDIA_VOICE;
            if (MessageObject.isStickerMessage(m)) return MEDIA_STICKER;
            if (MessageObject.isGifMessage(m)) return MEDIA_GIF;
            if (MessageObject.isVideoMessage(m)) return MEDIA_VIDEO;
            if (MessageObject.isMusicMessage(m)) return MEDIA_MUSIC;
            if (m.media instanceof TLRPC.TL_messageMediaDocument) return MEDIA_FILE;
        } catch (Throwable ignore) {
        }
        return MEDIA_OTHER;
    }

    // ---- storage ----------------------------------------------------------------------------------

    private static SQLiteDatabase db(int account) {
        if (account < 0 || account >= dbs.length) {
            return null;
        }
        if (dbs[account] != null) {
            return dbs[account];
        }
        try {
            final File file = new File(ApplicationLoader.getFilesDirFixed(), "igram_trash_" + account + ".db");
            final SQLiteDatabase db = SQLiteDatabase.openOrCreateDatabase(file, null);
            db.execSQL("CREATE TABLE IF NOT EXISTS trash (id INTEGER PRIMARY KEY AUTOINCREMENT, dialog_id INTEGER, mid INTEGER, from_id INTEGER, date INTEGER, deleted_at INTEGER, by_me INTEGER, text TEXT, media INTEGER, data BLOB, UNIQUE(dialog_id, mid))");
            db.execSQL("CREATE INDEX IF NOT EXISTS trash_deleted ON trash(deleted_at)");
            dbs[account] = db;
            return db;
        } catch (Throwable e) {
            FileLog.e(e);
            return null;
        }
    }

    private static void clean(int account) {
        final SQLiteDatabase db = db(account);
        if (db == null) {
            return;
        }
        try {
            final int border = (int) (System.currentTimeMillis() / 1000) - getDays(account) * 86400;
            db.execSQL("DELETE FROM trash WHERE deleted_at < " + border);
            db.execSQL("DELETE FROM trash WHERE id NOT IN (SELECT id FROM trash ORDER BY id DESC LIMIT " + MAX_ROWS + ")");
        } catch (Throwable e) {
            FileLog.e(e);
        }
    }

    // ---- reading (for the Trash screen) -----------------------------------------------------------

    public static final class Item {
        public long rowId;
        public long dialogId;
        public long fromId;
        public int mid;
        public int date;
        public int deletedAt;
        public boolean byMe;
        public String text;
        public int media;
    }

    public interface Callback<T> {
        void run(T value);
    }

    /** Loads the newest items (off the UI thread); the callback runs on the UI thread. */
    public static void load(int account, Callback<ArrayList<Item>> callback) {
        queue.postRunnable(() -> {
            final ArrayList<Item> list = new ArrayList<>();
            final SQLiteDatabase db = db(account);
            if (db != null) {
                Cursor c = null;
                try {
                    clean(account);
                    c = db.rawQuery("SELECT id, dialog_id, from_id, mid, date, deleted_at, by_me, text, media FROM trash ORDER BY deleted_at DESC, id DESC LIMIT 2000", null);
                    while (c.moveToNext()) {
                        final Item it = new Item();
                        it.rowId = c.getLong(0);
                        it.dialogId = c.getLong(1);
                        it.fromId = c.getLong(2);
                        it.mid = c.getInt(3);
                        it.date = c.getInt(4);
                        it.deletedAt = c.getInt(5);
                        it.byMe = c.getInt(6) != 0;
                        it.text = c.getString(7);
                        it.media = c.getInt(8);
                        list.add(it);
                    }
                } catch (Throwable e) {
                    FileLog.e(e);
                } finally {
                    if (c != null) {
                        c.close();
                    }
                }
            }
            org.telegram.messenger.AndroidUtilities.runOnUIThread(() -> callback.run(list));
        });
    }

    public static void delete(int account, long rowId) {
        queue.postRunnable(() -> {
            final SQLiteDatabase db = db(account);
            if (db != null) {
                try {
                    db.delete("trash", "id = ?", new String[]{String.valueOf(rowId)});
                } catch (Throwable e) {
                    FileLog.e(e);
                }
            }
        });
    }

    public static void clear(int account, Runnable done) {
        queue.postRunnable(() -> {
            final SQLiteDatabase db = db(account);
            if (db != null) {
                try {
                    db.execSQL("DELETE FROM trash");
                    db.execSQL("VACUUM");
                } catch (Throwable e) {
                    FileLog.e(e);
                }
            }
            if (done != null) {
                org.telegram.messenger.AndroidUtilities.runOnUIThread(done);
            }
        });
    }
}
