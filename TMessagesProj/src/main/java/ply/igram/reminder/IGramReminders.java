/*
 * iGram — message reminders: long-press a message → "Remind me" → pick a time → a local notification at that time
 * opens the chat at that message. GPL-3.0 (see LICENSE).
 *
 * Reminders are kept in SharedPreferences ("igram_reminders", one JSON array) and armed with AlarmManager:
 * exact (setExactAndAllowWhileIdle) when the app may schedule exact alarms, otherwise inexact
 * (setAndAllowWhileIdle, may be a few minutes late). AlarmManager forgets alarms on reboot, so
 * IGramReminderReceiver re-arms them on BOOT_COMPLETED / MY_PACKAGE_REPLACED, and LaunchActivity re-arms them once
 * per process. Nothing is sent to the server.
 * Confirmations are NeoToasts (Liquidum glass); the time is picked on Telegram's schedule picker (a GlassSheet-metric
 * bottom sheet), NeoUI has no date picker port in iGram yet.
 */
package ply.igram.reminder;

import android.Manifest;
import android.app.Activity;
import android.app.AlarmManager;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.text.TextUtils;

import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.ChatObject;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.UserObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.Components.AlertsCreator;
import org.telegram.ui.LaunchActivity;

import java.util.ArrayList;

public final class IGramReminders {

    public static final String ACTION_REMIND = "ply.igram.co.REMIND";
    public static final String EXTRA_ID = "igram_reminder_id";
    private static final String CHANNEL_ID = "igram_reminders";
    private static final int MAX_REMINDERS = 200;
    private static final int MAX_PREVIEW = 200;

    private static boolean armedThisProcess;

    private IGramReminders() {
    }

    public static final class Reminder {
        public int id;
        public int account;
        public long userId;
        public long dialogId;
        public int mid;
        public long topicId;
        public long when; // ms
        public String title;
        public String text;

        JSONObject toJson() throws Exception {
            final JSONObject o = new JSONObject();
            o.put("id", id);
            o.put("account", account);
            o.put("uid", userId);
            o.put("dialog", dialogId);
            o.put("mid", mid);
            o.put("topic", topicId);
            o.put("when", when);
            o.put("title", title != null ? title : "");
            o.put("text", text != null ? text : "");
            return o;
        }

        static Reminder fromJson(JSONObject o) {
            final Reminder r = new Reminder();
            r.id = o.optInt("id");
            r.account = o.optInt("account");
            r.userId = o.optLong("uid", 0);
            r.dialogId = o.optLong("dialog");
            r.mid = o.optInt("mid");
            r.topicId = o.optLong("topic");
            r.when = o.optLong("when");
            r.title = o.optString("title", "");
            r.text = o.optString("text", "");
            return r;
        }
    }

    /** Finds the account slot currently logged in as {@code uid}, or -1 if logged out / not present. */
    private static int resolveAccountForUser(long uid, int fallbackSlot) {
        if (uid == 0) {
            return fallbackSlot >= 0 && fallbackSlot < UserConfig.MAX_ACCOUNT_COUNT ? fallbackSlot : -1;
        }
        for (int i = 0; i < UserConfig.MAX_ACCOUNT_COUNT; i++) {
            try {
                final UserConfig uc = UserConfig.getInstance(i);
                if (uc.isClientActivated() && uc.getClientUserId() == uid) {
                    return i;
                }
            } catch (Throwable ignore) {
            }
        }
        return -1;
    }

    private static SharedPreferences prefs() {
        return ApplicationLoader.applicationContext.getSharedPreferences("igram_reminders", Context.MODE_PRIVATE);
    }

    private static synchronized ArrayList<Reminder> loadAll() {
        final ArrayList<Reminder> list = new ArrayList<>();
        try {
            final String raw = prefs().getString("list", null);
            if (!TextUtils.isEmpty(raw)) {
                final JSONArray arr = new JSONArray(raw);
                for (int i = 0; i < arr.length(); i++) {
                    final JSONObject o = arr.optJSONObject(i);
                    if (o != null) {
                        list.add(Reminder.fromJson(o));
                    }
                }
            }
        } catch (Throwable e) {
            FileLog.e(e);
        }
        return list;
    }

    private static synchronized void saveAll(ArrayList<Reminder> list) {
        try {
            final JSONArray arr = new JSONArray();
            for (int i = 0; i < list.size(); i++) {
                arr.put(list.get(i).toJson());
            }
            prefs().edit().putString("list", arr.toString()).apply();
        } catch (Throwable e) {
            FileLog.e(e);
        }
    }

    private static synchronized int nextId() {
        final SharedPreferences p = prefs();
        int id = p.getInt("next_id", 1);
        if (id <= 0 || id > 1_000_000_000) {
            id = 1;
        }
        p.edit().putInt("next_id", id + 1).apply();
        return id;
    }

    // ---- UI ---------------------------------------------------------------------------------------

    public static boolean canRemind(MessageObject mo) {
        return mo != null && mo.messageOwner != null && mo.getId() > 0 && !mo.scheduled && !mo.isSponsored()
                && !DialogObject.isEncryptedDialog(mo.getDialogId());
    }

    /** Message menu "Remind me": time picker, then arm the reminder. */
    public static void pick(BaseFragment fragment, MessageObject mo, long topicId) {
        if (fragment == null || fragment.getParentActivity() == null || !canRemind(mo)) {
            return;
        }
        final int account = fragment.getCurrentAccount();
        final long self = UserConfig.getInstance(account).getClientUserId();
        // dialogId = self: the picker titles itself "Set Reminder" and shows no "send when online" / repeat options
        AlertsCreator.createScheduleDatePickerDialog(fragment.getParentActivity(), self, 0, 0, true, (notify, date, repeat) -> {
            final long when = date * 1000L;
            if (when <= System.currentTimeMillis()) {
                toast(fragment.getParentActivity(), LocaleController.getString(R.string.IG_ReminderPast));
                return;
            }
            schedule(fragment.getParentActivity(), account, mo, topicId, when);
        }, null, new AlertsCreator.ScheduleDatePickerColors(fragment.getResourceProvider()), fragment.getResourceProvider());
    }

    private static void schedule(Activity activity, int account, MessageObject mo, long topicId, long when) {
        final Reminder r = new Reminder();
        r.id = nextId();
        r.account = account;
        r.userId = UserConfig.getInstance(account).getClientUserId();
        r.dialogId = mo.getDialogId();
        r.mid = mo.getId();
        r.topicId = topicId;
        r.when = when;
        r.title = dialogTitle(account, r.dialogId);
        CharSequence preview = null;
        try {
            preview = mo.messageText != null && mo.messageText.length() > 0 ? mo.messageText : mo.caption;
        } catch (Throwable ignore) {
        }
        String text = preview != null ? preview.toString() : "";
        if (TextUtils.isEmpty(text)) {
            text = LocaleController.getString(R.string.IG_ReminderMessage);
        }
        if (text.length() > MAX_PREVIEW) {
            text = text.substring(0, MAX_PREVIEW) + "…";
        }
        r.text = text;

        final ArrayList<Reminder> list = loadAll();
        list.add(r);
        while (list.size() > MAX_REMINDERS) {
            cancelAlarm(list.remove(0).id);
        }
        saveAll(list);
        final boolean exact = arm(r);
        askNotificationPermission(activity);
        toast(activity, LocaleController.formatString(R.string.IG_ReminderSet, LocaleController.formatDateTime(when / 1000, true))
                + (exact ? "" : "\n" + LocaleController.getString(R.string.IG_ReminderInexact)));
    }

    private static String dialogTitle(int account, long dialogId) {
        try {
            final MessagesController mc = MessagesController.getInstance(account);
            if (DialogObject.isUserDialog(dialogId)) {
                final TLRPC.User user = mc.getUser(dialogId);
                if (UserObject.isUserSelf(user)) {
                    return LocaleController.getString(R.string.SavedMessages);
                }
                return user != null ? UserObject.getUserName(user) : "";
            } else {
                final TLRPC.Chat chat = mc.getChat(-dialogId);
                return chat != null ? chat.title : "";
            }
        } catch (Throwable e) {
            return "";
        }
    }

    private static void toast(Context context, String text) {
        try {
            org.telegram.ui.Components.liquidum.NeoToast.show(text, 0, org.telegram.ui.Components.liquidum.NeoToast.LENGTH_LONG);
        } catch (Throwable ignore) {
        }
    }

    private static void askNotificationPermission(Activity activity) {
        if (Build.VERSION.SDK_INT >= 33 && activity != null
                && activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            try {
                activity.requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1700);
            } catch (Throwable ignore) {
            }
        }
    }

    // ---- alarms -----------------------------------------------------------------------------------

    private static PendingIntent alarmIntent(int id, boolean create) {
        final Context ctx = ApplicationLoader.applicationContext;
        final Intent intent = new Intent(ctx, IGramReminderReceiver.class);
        intent.setAction(ACTION_REMIND);
        intent.putExtra(EXTRA_ID, id);
        int flags = PendingIntent.FLAG_IMMUTABLE | (create ? PendingIntent.FLAG_UPDATE_CURRENT : PendingIntent.FLAG_NO_CREATE);
        return PendingIntent.getBroadcast(ctx, id, intent, flags);
    }

    /** Returns true when the alarm is exact. */
    private static boolean arm(Reminder r) {
        try {
            final AlarmManager am = (AlarmManager) ApplicationLoader.applicationContext.getSystemService(Context.ALARM_SERVICE);
            if (am == null) {
                return false;
            }
            final PendingIntent pi = alarmIntent(r.id, true);
            final long when = Math.max(r.when, System.currentTimeMillis() + 1000);
            final boolean exact = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms();
            if (exact) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, when, pi);
            } else {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, when, pi);
            }
            return exact;
        } catch (Throwable e) {
            FileLog.e(e);
            return false;
        }
    }

    private static void cancelAlarm(int id) {
        try {
            final PendingIntent pi = alarmIntent(id, false);
            if (pi != null) {
                final AlarmManager am = (AlarmManager) ApplicationLoader.applicationContext.getSystemService(Context.ALARM_SERVICE);
                if (am != null) {
                    am.cancel(pi);
                }
                pi.cancel();
            }
        } catch (Throwable ignore) {
        }
    }

    /** Boot / update / first resume of the process: arm every pending reminder again (overdue ones fire right away). */
    public static void rearmAll() {
        final ArrayList<Reminder> list = loadAll();
        for (int i = 0; i < list.size(); i++) {
            arm(list.get(i));
        }
    }

    /** LaunchActivity.onResume: once per process, cheap when there are no reminders. */
    public static void ensureArmed() {
        if (armedThisProcess) {
            return;
        }
        armedThisProcess = true;
        try {
            if (!TextUtils.isEmpty(prefs().getString("list", null))) {
                rearmAll();
            }
        } catch (Throwable ignore) {
        }
    }

    // ---- firing -----------------------------------------------------------------------------------

    static void fire(Context context, int id) {
        Reminder found = null;
        final ArrayList<Reminder> list = loadAll();
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).id == id) {
                found = list.remove(i);
                break;
            }
        }
        if (found == null) {
            return;
        }
        saveAll(list);
        showNotification(context, found);
    }

    private static void showNotification(Context context, Reminder r) {
        try {
            final int targetAccount = resolveAccountForUser(r.userId, r.account);
            if (targetAccount < 0) {
                // Original Telegram user is logged out: do not leak the reminder into another account in the same slot.
                return;
            }
            if (Build.VERSION.SDK_INT >= 33
                    && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                return;
            }
            if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) {
                return;
            }
            final NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (Build.VERSION.SDK_INT >= 26 && nm != null && nm.getNotificationChannel(CHANNEL_ID) == null) {
                final NotificationChannel channel = new NotificationChannel(CHANNEL_ID, LocaleController.getString(R.string.IG_Reminders), NotificationManager.IMPORTANCE_HIGH);
                channel.enableVibration(true);
                nm.createNotificationChannel(channel);
            }
            final Intent open = new Intent(context, LaunchActivity.class);
            open.setAction("com.tmessages.openchat" + Math.random() + Integer.MAX_VALUE);
            open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            open.putExtra("currentAccount", targetAccount);
            if (DialogObject.isUserDialog(r.dialogId)) {
                open.putExtra("userId", r.dialogId);
            } else {
                open.putExtra("chatId", -r.dialogId);
            }
            if (r.topicId != 0) {
                open.putExtra("topicId", r.topicId);
            }
            open.putExtra("message_id", r.mid);
            final PendingIntent content = PendingIntent.getActivity(context, r.id, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

            final String title = TextUtils.isEmpty(r.title)
                    ? LocaleController.getString(R.string.IG_Reminder)
                    : LocaleController.getString(R.string.IG_Reminder) + " · " + r.title;
            final NotificationCompat.Builder b = new NotificationCompat.Builder(context, CHANNEL_ID)
                    .setSmallIcon(uz.unnarsx.cherrygram.core.helpers.CGResourcesHelper.INSTANCE.getProperNotificationIcon())
                    .setContentTitle(title)
                    .setContentText(r.text)
                    .setStyle(new NotificationCompat.BigTextStyle().bigText(r.text))
                    .setCategory(NotificationCompat.CATEGORY_REMINDER)
                    .setPriority(NotificationCompat.PRIORITY_HIGH)
                    .setAutoCancel(true)
                    .setContentIntent(content);
            NotificationManagerCompat.from(context).notify("igram_reminder", r.id, b.build());
        } catch (SecurityException e) {
            // POST_NOTIFICATIONS not granted: nothing we can show
        } catch (Throwable e) {
            FileLog.e(e);
        }
    }
}
