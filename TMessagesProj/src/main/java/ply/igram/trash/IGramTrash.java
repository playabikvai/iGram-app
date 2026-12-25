/*
 * iGram — Trash: messages deleted by the other side (or by you) are kept on this device. GPL-3.0 (see LICENSE).
 *
 * Capture: MessagesStorage.markMessagesAsDeletedInternal calls capture() right before Telegram deletes rows from
 * messages_v2. The rows are read there (that thread already works on the database) and written to a separate
 * per-account SQLite file (igram_trash_<account>.db) on a background queue. Nothing is ever sent to the server.
 *
 * v2: every message type is kept, timed / view-once ones too, as the full serialized TLRPC.Message. A media file that
 * is on the device when the message goes away is copied to files/igram_trash/<account>/. Timed (TTL) media is also
 * captured when it arrives: its download is started right away (no viewing, no read receipt) and the file is copied
 * once loaded, so it survives the timer. Media that never reached the device can't be recovered.
 * "Show deleted messages in chats": messages deleted by others stay in the open chat with a trash mark, and are put
 * back from this database when the chat history is loaded again (the Telegram database itself is left as Telegram
 * keeps it, so unread counters and dialog previews are unaffected).
 */
package ply.igram.trash;

import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Color;
import android.graphics.drawable.ShapeDrawable;
import android.graphics.drawable.shapes.OvalShape;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ImageSpan;

import org.telegram.SQLite.SQLiteCursor;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLoader;
import org.telegram.messenger.ImageLocation;
import org.telegram.messenger.NotificationCenter;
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
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.Locale;

public final class IGramTrash {

    public static final String ENABLED = "enabled";
    public static final String MINE = "mine";
    public static final String GROUPS = "groups";
    public static final String SHOW_IN_CHAT = "show_in_chat";
    private static final long MAX_MEDIA_COPY = 300L * 1024 * 1024;
    public static final int DEFAULT_DAYS = 30;
    public static final int[] DAYS_OPTIONS = {1, 3, 7, 14, 30, 60, 90, 180, 365};
    private static final int MAX_ROWS = 10000;
    private static final long MAX_TOTAL_MEDIA_BYTES = 500L * 1024 * 1024;
    private static final long CLEAN_INTERVAL_MS = 10L * 60 * 1000;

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

    static final DispatchQueue queue = new DispatchQueue("iGramTrash"); // also used by IGramEditHistory
    static final DispatchQueue copyQueue = new DispatchQueue("igramTrashCopyQueue");
    private static final SQLiteDatabase[] dbs = new SQLiteDatabase[UserConfig.MAX_ACCOUNT_COUNT];
    private static final long[] dbUserIds = new long[UserConfig.MAX_ACCOUNT_COUNT];
    private static final boolean[] cleaned = new boolean[UserConfig.MAX_ACCOUNT_COUNT];
    private static final long[] lastCleanAt = new long[UserConfig.MAX_ACCOUNT_COUNT];
    private static final LinkedHashSet<String> mine = new LinkedHashSet<>();
    /** Like {@link #mine}, but not consumed by capture: ChatActivity asks it after the storage thread took the entry. */
    private static final LinkedHashSet<String> mineRecent = new LinkedHashSet<>();

    private IGramTrash() {
    }

    private static long userId(int account) {
        if (account < 0 || account >= UserConfig.MAX_ACCOUNT_COUNT) {
            return 0;
        }
        try {
            return UserConfig.getInstance(account).getClientUserId();
        } catch (Throwable e) {
            return 0;
        }
    }

    /** Stable per-account storage key based on Telegram userId (falls back to slot only while logged out). */
    private static String storageKey(int account) {
        final long uid = userId(account);
        return uid != 0 ? "u" + uid : "s" + account;
    }

    // ---- settings ---------------------------------------------------------------------------------

    private static SharedPreferences prefs() {
        return ApplicationLoader.applicationContext.getSharedPreferences("igram_trash", Context.MODE_PRIVATE);
    }

    public static boolean get(int account, String option) {
        try {
            return prefs().getBoolean(option + "_" + storageKey(account), !SHOW_IN_CHAT.equals(option));
        } catch (Throwable e) {
            return false;
        }
    }

    public static void set(int account, String option, boolean value) {
        prefs().edit().putBoolean(option + "_" + storageKey(account), value).apply();
    }

    public static int getDays(int account) {
        try {
            return prefs().getInt("days_" + storageKey(account), DEFAULT_DAYS);
        } catch (Throwable e) {
            return DEFAULT_DAYS;
        }
    }

    public static void setDays(int account, int days) {
        prefs().edit().putInt("days_" + storageKey(account), days).apply();
        queue.postRunnable(() -> clean(account));
    }

    /** True when a new deleted or timed message has been captured since Trash was last opened. */
    public static boolean hasUnread(int account) {
        try {
            return prefs().getBoolean("unread_" + storageKey(account), false);
        } catch (Throwable e) {
            return false;
        }
    }

    /** Clears the Trash unread dot for this account (userId-keyed). */
    public static void markSeen(int account) {
        try {
            final String key = "unread_" + storageKey(account);
            if (prefs().getBoolean(key, false)) {
                prefs().edit().putBoolean(key, false).apply();
            }
        } catch (Throwable ignore) {
        }
    }

    private static void markUnread(int account) {
        try {
            prefs().edit().putBoolean("unread_" + storageKey(account), true).apply();
        } catch (Throwable ignore) {
        }
    }

    /** Appends a small blue unread dot to a Trash menu/row title when unread messages exist. */
    public static CharSequence titleWithUnreadDot(int account, CharSequence title) {
        if (!hasUnread(account) || TextUtils.isEmpty(title)) {
            return title;
        }
        try {
            final SpannableStringBuilder ssb = new SpannableStringBuilder(title);
            ssb.append("  .");
            final int size = AndroidUtilities.dp(7);
            final ShapeDrawable dot = new ShapeDrawable(new OvalShape());
            dot.getPaint().setColor(Color.parseColor("#007AFF"));
            dot.setBounds(0, 0, size, size);
            ssb.setSpan(new ImageSpan(dot, ImageSpan.ALIGN_CENTER), ssb.length() - 1, ssb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            return ssb;
        } catch (Throwable e) {
            return title;
        }
    }

    // ---- who deleted ------------------------------------------------------------------------------

    /** MessagesController.deleteMessages: these ids are being deleted by the user. */
    /** Set by MessagesController while a timer (self-destruct / auto-delete) removes messages. */
    public static volatile boolean expiring;

    public static void noteMine(int account, long dialogId, ArrayList<Integer> ids) {
        if (expiring || ids == null || ids.isEmpty()) {
            return;
        }
        final String sk = storageKey(account);
        synchronized (mine) {
            for (int i = 0; i < ids.size(); i++) {
                final Integer mid = ids.get(i);
                if (mid == null) continue;
                mine.add(sk + "_" + dialogId + "_" + mid);
                mine.add(sk + "_0_" + mid);
                mineRecent.add(sk + "_" + mid);
            }
            while (mine.size() > 4000) {
                final Iterator<String> it = mine.iterator();
                it.next();
                it.remove();
            }
            while (mineRecent.size() > 2000) {
                final Iterator<String> it = mineRecent.iterator();
                it.next();
                it.remove();
            }
        }
    }

    private static boolean takeMine(int account, long dialogId, long uid, int mid) {
        final String sk = storageKey(account);
        synchronized (mine) {
            final boolean a = mine.remove(sk + "_" + dialogId + "_" + mid);
            final boolean b = mine.remove(sk + "_" + uid + "_" + mid);
            final boolean c = mine.remove(sk + "_0_" + mid);
            return a || b || c;
        }
    }

    /** True when the user deleted this message id recently from this device. */
    public static boolean wasMine(int account, int mid) {
        final String sk = storageKey(account);
        synchronized (mine) {
            return mineRecent.contains(sk + "_" + mid);
        }
    }

    // ---- capture ----------------------------------------------------------------------------------

    private static final class Row {
        long dialogId, fromId;
        int mid, date, mediaType;
        boolean byMe;
        String text;
        String mediaPath;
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
                if (mid == 0) {
                    continue;
                }
                if (!keepGroups && DialogObject.isChatDialog(uid)) {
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
                message.dialog_id = uid;
                final Row row = new Row();
                row.dialogId = uid;
                row.mid = mid;
                row.date = cursor.intValue(3);
                row.byMe = byMe;
                row.fromId = message.from_id != null ? DialogObject.getPeerDialogId(message.from_id) : uid;
                row.text = message.message != null ? message.message : "";
                row.mediaType = mediaType(message);
                // copy now: Telegram deletes the media file right after this method returns
                row.mediaPath = copyMediaOf(account, message, uid, mid);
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
                    cv.put("timed", 0);
                    cv.put("deleted", 1);
                    if (r.data != null) {
                        cv.put("data", r.data);
                    }
                    if (r.mediaPath != null) {
                        cv.put("media_path", r.mediaPath);
                    }
                    final long inserted = db.insertWithOnConflict("trash", null, cv, SQLiteDatabase.CONFLICT_IGNORE);
                    if (inserted == -1) {
                        // kept earlier as timed media: now it is really deleted; keep the data captured on arrival
                        final ContentValues up = new ContentValues();
                        up.put("deleted", 1);
                        up.put("deleted_at", deletedAt);
                        up.put("by_me", r.byMe ? 1 : 0);
                        db.update("trash", up, "dialog_id = ? AND mid = ? AND deleted = 0", new String[]{String.valueOf(r.dialogId), String.valueOf(r.mid)});
                        if (r.mediaPath != null) {
                            final ContentValues mp = new ContentValues();
                            mp.put("media_path", r.mediaPath);
                            db.update("trash", mp, "dialog_id = ? AND mid = ? AND media_path IS NULL", new String[]{String.valueOf(r.dialogId), String.valueOf(r.mid)});
                        }
                    }
                }
                db.setTransactionSuccessful();
                markUnread(account);
            } catch (Throwable e) {
                FileLog.e(e);
            } finally {
                try {
                    db.endTransaction();
                } catch (Throwable ignore) {
                }
            }
            final long nowMs = System.currentTimeMillis();
            if (!cleaned[account] || nowMs - lastCleanAt[account] > CLEAN_INTERVAL_MS) {
                cleaned[account] = true;
                lastCleanAt[account] = nowMs;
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

    static synchronized SQLiteDatabase db(int account) { // package-private: IGramEditHistory keeps its table in this file
        if (account < 0 || account >= dbs.length) {
            return null;
        }
        final long uid = userId(account);
        if (dbs[account] != null && dbUserIds[account] == uid) {
            return dbs[account];
        }
        if (dbs[account] != null) {
            // Different user logged into the same account slot: close previous user's DB immediately.
            try {
                dbs[account].close();
            } catch (Throwable ignore) {
            }
            dbs[account] = null;
            cleaned[account] = false;
        }
        try {
            final String dbName = uid != 0 ? "igram_trash_u" + uid + ".db" : "igram_trash_" + account + ".db";
            final File file = new File(ApplicationLoader.getFilesDirFixed(), dbName);
            final SQLiteDatabase db = SQLiteDatabase.openOrCreateDatabase(file, null);
            db.execSQL("CREATE TABLE IF NOT EXISTS trash (id INTEGER PRIMARY KEY AUTOINCREMENT, dialog_id INTEGER, mid INTEGER, from_id INTEGER, date INTEGER, deleted_at INTEGER, by_me INTEGER, text TEXT, media INTEGER, data BLOB, UNIQUE(dialog_id, mid))");
            db.execSQL("CREATE INDEX IF NOT EXISTS trash_deleted ON trash(deleted_at)");
            if (db.getVersion() < 2) {
                try { db.execSQL("ALTER TABLE trash ADD COLUMN media_path TEXT"); } catch (Throwable ignore) { }
                try { db.execSQL("ALTER TABLE trash ADD COLUMN timed INTEGER DEFAULT 0"); } catch (Throwable ignore) { }
                try { db.execSQL("ALTER TABLE trash ADD COLUMN deleted INTEGER DEFAULT 1"); } catch (Throwable ignore) { }
                db.execSQL("CREATE INDEX IF NOT EXISTS trash_dialog ON trash(dialog_id, mid)");
                db.setVersion(2);
            }
            dbs[account] = db;
            dbUserIds[account] = uid;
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
            final String where = "deleted_at < " + border + " OR id NOT IN (SELECT id FROM trash ORDER BY id DESC LIMIT " + MAX_ROWS + ")";
            deleteFilesWhere(db, where, null);
            db.execSQL("DELETE FROM trash WHERE " + where);
            enforceMediaStorageCap(account, db);
        } catch (Throwable e) {
            FileLog.e(e);
        }
    }

    /** Prunes oldest media-bearing trash rows safely if cached files exceed MAX_TOTAL_MEDIA_BYTES. */
    private static void enforceMediaStorageCap(int account, SQLiteDatabase db) {
        try {
            final File dir = mediaDir(account);
            final File[] files = dir.listFiles();
            if (files == null || files.length == 0) {
                return;
            }
            long total = 0;
            for (int i = 0; i < files.length; i++) {
                total += files[i].length();
            }
            if (total <= MAX_TOTAL_MEDIA_BYTES) {
                return;
            }
            final ArrayList<Long> pruneIds = new ArrayList<>();
            Cursor c = null;
            try {
                c = db.rawQuery("SELECT id, media_path FROM trash WHERE media_path IS NOT NULL ORDER BY deleted_at ASC, id ASC", null);
                while (c.moveToNext() && total > MAX_TOTAL_MEDIA_BYTES) {
                    final long id = c.getLong(0);
                    final String path = c.getString(1);
                    if (path != null) {
                        final File f = new File(path);
                        final long len = f.exists() ? f.length() : 0;
                        try {
                            f.delete();
                        } catch (Throwable ignore) {
                        }
                        total -= len;
                    }
                    pruneIds.add(id);
                }
            } finally {
                if (c != null) {
                    c.close();
                }
            }
            if (!pruneIds.isEmpty()) {
                db.execSQL("DELETE FROM trash WHERE id IN (" + TextUtils.join(",", pruneIds) + ")");
            }
        } catch (Throwable e) {
            FileLog.e(e);
        }
    }

    // ---- media files ------------------------------------------------------------------------------

    private static File mediaDir(int account) {
        final long uid = userId(account);
        final String folder = uid != 0 ? "u" + uid : String.valueOf(account);
        final File dir = new File(new File(ApplicationLoader.getFilesDirFixed(), "igram_trash"), folder);
        if (!dir.exists()) {
            dir.mkdirs();
        }
        return dir;
    }

    /** Copies the message's media file, when it is on the device, into the trash folder. Any thread; returns the copy or null. */
    static String copyMediaOf(int account, TLRPC.Message message, long dialogId, int mid) {
        if (message == null || message.media == null || message.media instanceof TLRPC.TL_messageMediaEmpty) {
            return null;
        }
        try {
            File src = null;
            if (!TextUtils.isEmpty(message.attachPath)) {
                final File f = new File(message.attachPath);
                if (f.exists() && f.length() > 0) {
                    src = f;
                }
            }
            if (src == null) {
                final FileLoader loader = FileLoader.getInstance(account);
                File f = loader.getPathToMessage(message, false, false);
                if (f == null || !f.exists() || f.length() == 0) {
                    f = loader.getPathToMessage(message, true, false);
                }
                if (f != null && f.exists() && f.length() > 0) {
                    src = f;
                }
            }
            if (src == null) {
                return null;
            }
            return copyFile(account, src, dialogId, mid);
        } catch (Throwable e) {
            FileLog.e(e);
            return null;
        }
    }

    private static String copyFile(int account, File src, long dialogId, int mid) {
        if (src == null || !src.exists() || src.length() <= 0 || src.length() > MAX_MEDIA_COPY) {
            return null;
        }
        final File dst = new File(mediaDir(account), dialogId + "_" + mid + "_" + src.getName());
        if (dst.exists() && dst.length() == src.length()) {
            return dst.getAbsolutePath();
        }
        try {
            android.system.Os.link(src.getAbsolutePath(), dst.getAbsolutePath()); // instant when on the same volume
            return dst.getAbsolutePath();
        } catch (Throwable ignore) {
        }
        FileInputStream in = null;
        FileOutputStream out = null;
        try {
            in = new FileInputStream(src);
            out = new FileOutputStream(dst);
            final byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            out.flush();
            return dst.getAbsolutePath();
        } catch (Throwable e) {
            FileLog.e(e);
            try {
                dst.delete();
            } catch (Throwable ignore2) {
            }
            return null;
        } finally {
            try { if (in != null) in.close(); } catch (Throwable ignore) { }
            try { if (out != null) out.close(); } catch (Throwable ignore) { }
        }
    }

    private static void deleteFilesWhere(SQLiteDatabase db, String where, String[] args) {
        Cursor c = null;
        try {
            c = db.rawQuery("SELECT media_path FROM trash WHERE (" + where + ") AND media_path IS NOT NULL", args);
            while (c.moveToNext()) {
                final String path = c.getString(0);
                if (path != null) {
                    try {
                        new File(path).delete();
                    } catch (Throwable ignore) {
                    }
                }
            }
        } catch (Throwable e) {
            FileLog.e(e);
        } finally {
            if (c != null) {
                c.close();
            }
        }
    }

    // ---- timed (self-destructing / view-once) messages: kept when they arrive ---------------------

    private static final HashMap<String, long[]> pendingLoads = new HashMap<>(); // UI thread only
    private static final boolean[] observing = new boolean[UserConfig.MAX_ACCOUNT_COUNT];

    private static final NotificationCenter.NotificationCenterDelegate fileObserver = (id, account, args) -> {
        if (id != NotificationCenter.fileLoaded || args == null || args.length < 2 || !(args[0] instanceof String) || !(args[1] instanceof File)) {
            return;
        }
        final long[] key = pendingLoads.remove(storageKey(account) + "_" + args[0]);
        if (key == null) {
            return;
        }
        final File file = (File) args[1];
        copyQueue.postRunnable(() -> {
            final String path = copyFile(account, file, key[0], (int) key[1]);
            if (path == null) {
                return;
            }
            queue.postRunnable(() -> {
                final SQLiteDatabase db = db(account);
                if (db == null) {
                    return;
                }
                try {
                    final ContentValues cv = new ContentValues();
                    cv.put("media_path", path);
                    db.update("trash", cv, "dialog_id = ? AND mid = ?", new String[]{String.valueOf(key[0]), String.valueOf(key[1])});
                } catch (Throwable e) {
                    FileLog.e(e);
                }
            });
        });
    };

    private static boolean isTimed(TLRPC.Message m) {
        return m != null && (m.media != null && m.media.ttl_seconds > 0 || DialogObject.isEncryptedDialog(m.dialog_id) && m.ttl > 0);
    }

    /**
     * MessagesController.updateInterfaceWithMessages (UI thread): new incoming messages. Timed ones are stored right
     * away and their media download is started, without opening them, so nothing is reported as viewed.
     */
    public static void onNewMessages(int account, ArrayList<MessageObject> messages) {
        if (messages == null || messages.isEmpty() || account < 0 || account >= observing.length || !get(account, ENABLED)) {
            return;
        }
        try {
            for (int i = 0; i < messages.size(); i++) {
                final MessageObject mo = messages.get(i);
                if (mo == null || mo.messageOwner == null || mo.isOut() || mo.getId() == 0 || !isTimed(mo.messageOwner)) {
                    continue;
                }
                final TLRPC.Message m = mo.messageOwner;
                final long dialogId = mo.getDialogId();
                if (DialogObject.isChatDialog(dialogId) && !get(account, GROUPS)) {
                    continue;
                }
                final int mid = mo.getId();
                final byte[] data;
                try {
                    final SerializedData sd = new SerializedData(m.getObjectSize());
                    m.serializeToStream(sd);
                    data = sd.toByteArray();
                    sd.cleanup();
                } catch (Throwable e) {
                    continue;
                }
                final long fromId = m.from_id != null ? DialogObject.getPeerDialogId(m.from_id) : dialogId;
                final String text = m.message != null ? m.message : "";
                final int media = mediaType(m);
                final int date = m.date;
                final File existing = m.media != null ? FileLoader.getInstance(account).getPathToMessage(m) : null;
                queue.postRunnable(() -> {
                    final SQLiteDatabase db = db(account);
                    if (db == null) {
                        return;
                    }
                    try {
                        final ContentValues cv = new ContentValues();
                        cv.put("dialog_id", dialogId);
                        cv.put("mid", mid);
                        cv.put("from_id", fromId);
                        cv.put("date", date);
                        cv.put("deleted_at", (int) (System.currentTimeMillis() / 1000));
                        cv.put("by_me", 0);
                        cv.put("text", text);
                        cv.put("media", media);
                        cv.put("data", data);
                        cv.put("timed", 1);
                        cv.put("deleted", 0);
                        if (db.insertWithOnConflict("trash", null, cv, SQLiteDatabase.CONFLICT_IGNORE) != -1) {
                            markUnread(account);
                        }
                        if (existing != null && existing.exists()) {
                            copyQueue.postRunnable(() -> {
                                final String path = copyFile(account, existing, dialogId, mid);
                                if (path != null) {
                                    queue.postRunnable(() -> {
                                        final SQLiteDatabase db2 = db(account);
                                        if (db2 == null) {
                                            return;
                                        }
                                        try {
                                            final ContentValues mp = new ContentValues();
                                            mp.put("media_path", path);
                                            db2.update("trash", mp, "dialog_id = ? AND mid = ? AND media_path IS NULL",
                                                    new String[]{String.valueOf(dialogId), String.valueOf(mid)});
                                        } catch (Throwable e) {
                                            FileLog.e(e);
                                        }
                                    });
                                }
                            });
                        }
                    } catch (Throwable e) {
                        FileLog.e(e);
                    }
                });
                if (m.media != null && (existing == null || !existing.exists())) {
                    startDownload(account, mo, dialogId, mid);
                }
            }
        } catch (Throwable e) {
            FileLog.e(e);
        }
    }

    private static void startDownload(int account, MessageObject mo, long dialogId, int mid) {
        final TLRPC.Message m = mo.messageOwner;
        final String name = FileLoader.getMessageFileName(m);
        if (TextUtils.isEmpty(name)) {
            return;
        }
        if (!observing[account]) {
            observing[account] = true;
            NotificationCenter.getInstance(account).addObserver(fileObserver, NotificationCenter.fileLoaded);
        }
        pendingLoads.put(storageKey(account) + "_" + name, new long[]{dialogId, mid});
        final FileLoader loader = FileLoader.getInstance(account);
        if (m.media instanceof TLRPC.TL_messageMediaPhoto && m.media.photo != null) {
            final TLRPC.PhotoSize size = FileLoader.getClosestPhotoSizeWithSize(m.media.photo.sizes, AndroidUtilities.getPhotoSize(true), false, null, true);
            if (size != null) {
                loader.loadFile(ImageLocation.getForPhoto(size, m.media.photo), mo, "jpg", FileLoader.PRIORITY_HIGH, 1);
            }
        } else if (m.media instanceof TLRPC.TL_messageMediaDocument && m.media.document != null) {
            loader.loadFile(m.media.document, mo, FileLoader.PRIORITY_HIGH, 1);
        }
    }

    // ---- show deleted messages in chats -----------------------------------------------------------

    public static boolean showInChat(int account) {
        return get(account, ENABLED) && get(account, SHOW_IN_CHAT);
    }

    /**
     * Turns a stored row into a displayable Message: timers removed (view-once is viewable, no countdown) and the kept
     * media file put back where Telegram's cells look for it, so photos, videos and voice play from it. Any thread.
     */
    static TLRPC.Message toMessage(int account, long dialogId, byte[] data, String mediaPath) {
        if (data == null) {
            return null;
        }
        try {
            final SerializedData sd = new SerializedData(data);
            final TLRPC.Message m = TLRPC.Message.TLdeserialize(sd, sd.readInt32(false), false);
            sd.cleanup();
            if (m == null) {
                return null;
            }
            m.dialog_id = dialogId;
            m.ttl = 0;
            m.destroyTime = 0;
            m.destroyTimeMillis = 0;
            m.media_unread = false;
            m.unread = false;
            if (m.media != null) {
                m.media.ttl_seconds = 0;
                m.media.flags &= ~4;
                if (!TextUtils.isEmpty(mediaPath)) {
                    final File kept = new File(mediaPath);
                    if (kept.exists()) {
                        try {
                            final File target = FileLoader.getInstance(account).getPathToMessage(m, false, false);
                            if (target != null && !TextUtils.isEmpty(target.getName()) && !target.exists()) {
                                final File parent = target.getParentFile();
                                if (parent != null && (parent.exists() || parent.mkdirs())) {
                                    copyQueue.postRunnable(() -> copyPlain(kept, target));
                                }
                            }
                        } catch (Throwable ignore) {
                        }
                        m.attachPath = mediaPath;
                    }
                }
            }
            return m;
        } catch (Throwable e) {
            FileLog.e(e);
            return null;
        }
    }

    private static void copyPlain(File src, File dst) {
        FileInputStream in = null;
        FileOutputStream out = null;
        try {
            in = new FileInputStream(src);
            out = new FileOutputStream(dst);
            final byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
        } catch (Throwable e) {
            try {
                dst.delete();
            } catch (Throwable ignore) {
            }
        } finally {
            try { if (in != null) in.close(); } catch (Throwable ignore) { }
            try { if (out != null) out.close(); } catch (Throwable ignore) { }
        }
    }

    /**
     * MessagesController.processLoadedMessages (background thread, before the UI gets the page): puts messages
     * deleted by others back into a loaded page of a regular chat history, marked {@link MessageObject#igramDeleted}.
     * Only ids inside the page's range (or newer, for the newest page) are added, in id order.
     */
    public static void injectKept(int account, long dialogId, ArrayList<MessageObject> objects, boolean newestPage) {
        if (objects == null || dialogId == 0 || DialogObject.isEncryptedDialog(dialogId) || !showInChat(account)) {
            return;
        }
        int lo = Integer.MAX_VALUE, hi = 0;
        final HashSet<Integer> present = new HashSet<>();
        for (int i = 0; i < objects.size(); i++) {
            final int id = objects.get(i).getId();
            if (id > 0) {
                lo = Math.min(lo, id);
                hi = Math.max(hi, id);
                present.add(id);
            }
        }
        if (hi == 0) {
            return;
        }
        if (newestPage) {
            hi = Integer.MAX_VALUE;
        }
        final SQLiteDatabase db = db(account);
        if (db == null) {
            return;
        }
        final ArrayList<MessageObject> add = new ArrayList<>();
        Cursor c = null;
        try {
            c = db.rawQuery("SELECT mid, data, media_path FROM trash WHERE dialog_id = ? AND deleted = 1 AND by_me = 0 AND mid > ? AND mid < ? ORDER BY mid DESC LIMIT 200",
                    new String[]{String.valueOf(dialogId), String.valueOf(lo), String.valueOf(hi)});
            while (c.moveToNext()) {
                final int mid = c.getInt(0);
                if (present.contains(mid)) {
                    continue;
                }
                final TLRPC.Message m = toMessage(account, dialogId, c.getBlob(1), c.getString(2));
                if (m == null || m.id != mid) {
                    continue;
                }
                final MessageObject mo = new MessageObject(account, m, true, true);
                mo.igramDeleted = true;
                add.add(mo);
            }
        } catch (Throwable e) {
            FileLog.e(e);
        } finally {
            if (c != null) {
                c.close();
            }
        }
        for (int i = 0; i < add.size(); i++) {
            final MessageObject mo = add.get(i);
            final int id = mo.getId();
            int pos = objects.size();
            for (int j = 0; j < objects.size(); j++) {
                final int other = objects.get(j).getId();
                if (other > 0 && other < id) {
                    pos = j;
                    break;
                }
            }
            objects.add(pos, mo);
        }
    }

    // ---- reading (for the Trash screens) ----------------------------------------------------------

    public static final int SORT_NEWEST_DELETION = 0;
    public static final int SORT_OLDEST_DELETION = 1;
    public static final int SORT_SENT_DATE = 2;
    public static final int SORT_MOST_MESSAGES = 3;

    /** One row of the Trash main screen: a dialog that has kept messages. */
    public static final class DialogSummary {
        public long dialogId;
        public int count;
        public int lastDeletedAt;
        public int firstDeletedAt;
        public int lastSentDate;
        public String lastText;
        public int lastMedia;
        public boolean lastByMe;
        public boolean lastTimed;
        public String allText; // lowercased texts, for search
    }

    public static final class Item {
        public long rowId;
        public long dialogId;
        public long fromId;
        public int mid;
        public int date;
        public int deletedAt;
        public boolean byMe;
        public boolean timed;
        public boolean deleted;
        public String text;
        public int media;
        public String mediaPath;
        public TLRPC.Message message;
    }

    public interface Callback<T> {
        void run(T value);
    }

    public static void loadDialogs(int account, int sort, Callback<ArrayList<DialogSummary>> callback) {
        queue.postRunnable(() -> {
            final ArrayList<DialogSummary> list = new ArrayList<>();
            final SQLiteDatabase db = db(account);
            if (db != null) {
                Cursor c = null;
                try {
                    clean(account);
                    final String order;
                    switch (sort) {
                        case SORT_OLDEST_DELETION: order = "g.min_del ASC"; break;
                        case SORT_SENT_DATE: order = "g.max_date DESC"; break;
                        case SORT_MOST_MESSAGES: order = "g.cnt DESC, g.max_del DESC"; break;
                        default: order = "g.max_del DESC"; break;
                    }
                    final String sql = "SELECT g.dialog_id, g.cnt, g.max_del, g.min_del, g.max_date, "
                            + "SUBSTR(t.text, 1, 200), t.media, t.by_me, t.timed, LOWER(SUBSTR(COALESCE(t.text, ''), 1, 200)) "
                            + "FROM (SELECT dialog_id, COUNT(*) AS cnt, MAX(deleted_at) AS max_del, MIN(deleted_at) AS min_del, "
                            + "MAX(date) AS max_date, MAX(id) AS last_id FROM trash GROUP BY dialog_id) g "
                            + "LEFT JOIN trash t ON t.id = g.last_id ORDER BY " + order;
                    c = db.rawQuery(sql, null);
                    while (c.moveToNext()) {
                        final DialogSummary d = new DialogSummary();
                        d.dialogId = c.getLong(0);
                        d.count = c.getInt(1);
                        d.lastDeletedAt = c.getInt(2);
                        d.firstDeletedAt = c.getInt(3);
                        d.lastSentDate = c.getInt(4);
                        d.lastText = c.getString(5);
                        d.lastMedia = c.getInt(6);
                        d.lastByMe = c.getInt(7) != 0;
                        d.lastTimed = c.getInt(8) != 0;
                        d.allText = c.getString(9);
                        list.add(d);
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

    /** Every kept message of one dialog, oldest first, with its Message rebuilt for display. */
    public static void loadDialog(int account, long dialogId, Callback<ArrayList<Item>> callback) {
        queue.postRunnable(() -> {
            final ArrayList<Item> list = new ArrayList<>();
            final SQLiteDatabase db = db(account);
            if (db != null) {
                Cursor c = null;
                try {
                    c = db.rawQuery("SELECT id, dialog_id, from_id, mid, date, deleted_at, by_me, text, media, data, media_path, timed, deleted FROM trash WHERE dialog_id = ? ORDER BY date ASC, mid ASC LIMIT 3000",
                            new String[]{String.valueOf(dialogId)});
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
                        it.mediaPath = c.getString(10);
                        it.timed = !c.isNull(11) && c.getInt(11) != 0;
                        it.deleted = c.isNull(12) || c.getInt(12) != 0;
                        it.message = toMessage(account, it.dialogId, c.getBlob(9), it.mediaPath);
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
            AndroidUtilities.runOnUIThread(() -> callback.run(list));
        });
    }

    public static void delete(int account, long rowId) {
        queue.postRunnable(() -> {
            final SQLiteDatabase db = db(account);
            if (db != null) {
                try {
                    final String[] args = new String[]{String.valueOf(rowId)};
                    deleteFilesWhere(db, "id = ?", args);
                    db.delete("trash", "id = ?", args);
                } catch (Throwable e) {
                    FileLog.e(e);
                }
            }
        });
    }

    public static void deleteDialog(int account, long dialogId, Runnable done) {
        queue.postRunnable(() -> {
            final SQLiteDatabase db = db(account);
            if (db != null) {
                try {
                    final String[] args = new String[]{String.valueOf(dialogId)};
                    deleteFilesWhere(db, "dialog_id = ?", args);
                    db.delete("trash", "dialog_id = ?", args);
                } catch (Throwable e) {
                    FileLog.e(e);
                }
            }
            if (done != null) {
                AndroidUtilities.runOnUIThread(done);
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
            try {
                final File[] files = mediaDir(account).listFiles();
                if (files != null) {
                    for (File f : files) {
                        f.delete();
                    }
                }
            } catch (Throwable ignore) {
            }
            if (done != null) {
                AndroidUtilities.runOnUIThread(done);
            }
        });
    }
}
