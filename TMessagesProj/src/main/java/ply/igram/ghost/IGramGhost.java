/*
 * iGram — Ghost Mode. GPL-3.0 (see LICENSE).
 *
 * Per account. When on, the requests that tell other people what you do are kept from the server:
 *  - read receipts: messages.readHistory, channels.readHistory, messages.readDiscussion,
 *    messages/channels.readMessageContents, messages.readReactions, messages.readMentions,
 *    messages.readEncryptedHistory (and the secret-chat "read" service message, at its call site);
 *    messages.getMessagesViews is sent with increment=false
 *  - typing: messages.setTyping, messages.setEncryptedTyping
 *  - online: account.updateStatus always goes out with offline=true (the periodic online ping is skipped);
 *    the server also marks an account online when it sends, edits, reacts, votes or deletes, so after every
 *    such request is answered iGram sends offline=true again (debounced), and on turn-on and every foreground
 *  - stories: stories.readStories, stories.incrementStoryViews
 * Everything is filtered in ConnectionsManager.sendRequestInternal, so every code path is covered. Local state
 * (unread counters, seen stories) still updates as usual. Sending, calls and sync are never touched.
 */
package ply.igram.ghost;

import android.content.Context;
import android.content.SharedPreferences;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.TLObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.tgnet.tl.TL_account;
import org.telegram.tgnet.tl.TL_stories;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

public final class IGramGhost {

    public static final String ENABLED = "enabled";
    public static final String READS = "reads";
    public static final String TYPING = "typing";
    public static final String OFFLINE = "offline";
    public static final String STORIES = "stories";
    public static final String READ_ON_REPLY = "read_on_reply";
    public static final String ONLINE_DELAY = "online_delay";
    public static final int DEFAULT_ONLINE_DELAY = 20;
    public static final int[] ONLINE_DELAY_OPTIONS = {0, 5, 10, 20, 30, 45, 60, 90, 120};

    private static final int N = UserConfig.MAX_ACCOUNT_COUNT;
    private static final boolean[] loaded = new boolean[N];
    private static final boolean[] enabled = new boolean[N];
    private static final boolean[] reads = new boolean[N];
    private static final boolean[] typing = new boolean[N];
    private static final boolean[] offline = new boolean[N];
    private static final boolean[] stories = new boolean[N];
    private static final boolean[] readOnReply = new boolean[N];
    private static final int[] onlineDelay = new int[N];

    /** Requests iGram itself sends on purpose (read on reply) pass the filter once. */
    private static final Set<TLObject> allowOnce = Collections.synchronizedSet(Collections.newSetFromMap(new IdentityHashMap<TLObject, Boolean>()));

    private IGramGhost() {
    }

    private static SharedPreferences prefs() {
        return ApplicationLoader.applicationContext.getSharedPreferences("igram_ghost", Context.MODE_PRIVATE);
    }

    private static String key(String option, int account) {
        return option + "_" + account;
    }

    private static boolean valid(int account) {
        return account >= 0 && account < N;
    }

    private static synchronized void ensure(int account) {
        if (loaded[account]) {
            return;
        }
        try {
            final SharedPreferences p = prefs();
            enabled[account] = p.getBoolean(key(ENABLED, account), false);
            reads[account] = p.getBoolean(key(READS, account), true);
            typing[account] = p.getBoolean(key(TYPING, account), true);
            offline[account] = p.getBoolean(key(OFFLINE, account), true);
            stories[account] = p.getBoolean(key(STORIES, account), true);
            readOnReply[account] = p.getBoolean(key(READ_ON_REPLY, account), false);
            onlineDelay[account] = Math.max(0, Math.min(120, p.getInt(key(ONLINE_DELAY, account), DEFAULT_ONLINE_DELAY)));
        } catch (Throwable ignore) {
        }
        loaded[account] = true;
    }

    public static boolean get(int account, String option) {
        if (!valid(account)) {
            return false;
        }
        ensure(account);
        switch (option) {
            case ENABLED: return enabled[account];
            case READS: return reads[account];
            case TYPING: return typing[account];
            case OFFLINE: return offline[account];
            case STORIES: return stories[account];
            case READ_ON_REPLY: return readOnReply[account];
        }
        return false;
    }

    public static void set(int account, String option, boolean value) {
        if (!valid(account)) {
            return;
        }
        ensure(account);
        final boolean wasOffline = isOffline(account);
        synchronized (IGramGhost.class) {
            switch (option) {
                case ENABLED: enabled[account] = value; break;
                case READS: reads[account] = value; break;
                case TYPING: typing[account] = value; break;
                case OFFLINE: offline[account] = value; break;
                case STORIES: stories[account] = value; break;
                case READ_ON_REPLY: readOnReply[account] = value; break;
                default: return;
            }
        }
        try {
            prefs().edit().putBoolean(key(option, account), value).apply();
        } catch (Throwable ignore) {
        }
        final boolean nowOffline = isOffline(account);
        if (wasOffline != nowOffline) {
            pushStatus(account, nowOffline);
        }
    }

    /** "Delayed online": seconds after the app comes to the foreground before "online" may be sent. */
    public static int getOnlineDelay(int account) {
        if (!valid(account)) {
            return DEFAULT_ONLINE_DELAY;
        }
        ensure(account);
        return onlineDelay[account];
    }

    public static void setOnlineDelay(int account, int seconds) {
        if (!valid(account)) {
            return;
        }
        ensure(account);
        onlineDelay[account] = Math.max(0, Math.min(120, seconds));
        try {
            prefs().edit().putInt(key(ONLINE_DELAY, account), onlineDelay[account]).apply();
        } catch (Throwable ignore) {
        }
    }

    public static long onlineDelayMs(int account) {
        return getOnlineDelay(account) * 1000L;
    }

    /** True during the grace window right after the app came to the foreground: no "online" may leave the device then. */
    public static boolean inOnlineGrace(int account) {
        final long delay = onlineDelayMs(account);
        if (delay <= 0) {
            return false;
        }
        final long resumed = ApplicationLoader.mainInterfacePausedStageQueueTime;
        if (resumed == 0) {
            return false; // in the background "online" is never sent anyway; typing then is not ours to block
        }
        return Math.abs(System.currentTimeMillis() - resumed) <= delay;
    }

    public static boolean isEnabled(int account) {
        return get(account, ENABLED);
    }

    public static boolean toggle(int account) {
        final boolean value = !isEnabled(account);
        set(account, ENABLED, value);
        notifyChanged();
        return value;
    }

    /** UI-thread listeners told when Ghost Mode is switched (header ghost glyph). */
    private static final java.util.ArrayList<Runnable> listeners = new java.util.ArrayList<>();

    public static void addListener(Runnable r) {
        if (r != null && !listeners.contains(r)) {
            listeners.add(r);
        }
    }

    public static void removeListener(Runnable r) {
        listeners.remove(r);
    }

    public static void notifyChanged() {
        AndroidUtilities.runOnUIThread(() -> {
            for (int i = 0; i < listeners.size(); i++) {
                try {
                    listeners.get(i).run();
                } catch (Throwable ignore) {
                }
            }
        });
    }

    /** Ghost mode wants this account shown offline (used by MessagesController's status timer). */
    public static boolean isOffline(int account) {
        return valid(account) && get(account, ENABLED) && get(account, OFFLINE);
    }

    public static boolean hidesReads(int account) {
        return valid(account) && get(account, ENABLED) && get(account, READS);
    }

    /** Sets offline right away when ghost turns on; when it turns off the status timer sends "online" on its next tick. */
    private static void pushStatus(int account, boolean nowOffline) {
        if (!nowOffline) {
            return; // MessagesController.updateTimerProc pushes online within a second (offlineSent is true)
        }
        sendOffline(account);
    }

    /**
     * Called for every outgoing request (stage queue). Returns true when the request must not be sent.
     * May adjust a request in place (status offline, views without increment).
     */
    public static boolean filter(int account, TLObject request) {
        if (request == null || !valid(account)) {
            return false;
        }
        ensure(account);
        if (!enabled[account]) {
            // delayed online: nothing that shows "online" or "typing" during the grace window
            if (request instanceof TL_account.updateStatus && !((TL_account.updateStatus) request).offline && inOnlineGrace(account)) {
                // rewritten, not dropped, so MessagesController's status state machine still gets its answer
                ((TL_account.updateStatus) request).offline = true;
                return false;
            }
            return false; // typing is never blocked while Ghost is off
        }
        if (!allowOnce.isEmpty() && allowOnce.remove(request)) {
            return false;
        }
        if (offline[account] && request instanceof TL_account.updateStatus) {
            ((TL_account.updateStatus) request).offline = true;
            return false;
        }
        if (typing[account] && (request instanceof TLRPC.TL_messages_setTyping || request instanceof TLRPC.TL_messages_setEncryptedTyping)) {
            return true;
        }
        if (reads[account]) {
            if (request instanceof TLRPC.TL_messages_readHistory
                    || request instanceof TLRPC.TL_channels_readHistory
                    || request instanceof TLRPC.TL_messages_readDiscussion
                    || request instanceof TLRPC.TL_messages_readMessageContents
                    || request instanceof TLRPC.TL_channels_readMessageContents
                    || request instanceof TLRPC.TL_messages_readReactions
                    || request instanceof TLRPC.TL_messages_readMentions
                    || request instanceof TLRPC.TL_messages_readEncryptedHistory
                    || request instanceof TLRPC.TL_messages_readSavedHistory) {
                return true;
            }
            if (request instanceof TLRPC.TL_messages_getMessagesViews) {
                ((TLRPC.TL_messages_getMessagesViews) request).increment = false;
                return false;
            }
        }
        if (stories[account] && (request instanceof TL_stories.TL_stories_readStories || request instanceof TL_stories.TL_stories_incrementStoryViews)) {
            return true;
        }
        return false;
    }

    /**
     * The reply a blocked request gets. Methods that return Bool get a synthetic boolTrue so callers see a normal
     * success (no retry, typing state resets); methods returning pts (affectedMessages/affectedHistory) or
     * vectors get null and the caller receives an error, which every caller of them ignores without retrying.
     */
    public static TLObject syntheticResponse(TLObject request) {
        if (request instanceof TLRPC.TL_messages_setTyping
                || request instanceof TLRPC.TL_messages_setEncryptedTyping
                || request instanceof TLRPC.TL_messages_readEncryptedHistory
                || request instanceof TLRPC.TL_messages_readDiscussion
                || request instanceof TLRPC.TL_messages_readSavedHistory
                || request instanceof TL_stories.TL_stories_incrementStoryViews) {
            return new TLRPC.TL_boolTrue();
        }
        return null;
    }

    /** Requests after which the server counts the account as active (shows it online). */
    public static boolean isActivity(TLObject r) {
        return r instanceof TLRPC.TL_messages_sendMessage
                || r instanceof TLRPC.TL_messages_sendMedia
                || r instanceof TLRPC.TL_messages_sendMultiMedia
                || r instanceof TLRPC.TL_messages_forwardMessages
                || r instanceof TLRPC.TL_messages_sendInlineBotResult
                || r instanceof TLRPC.TL_messages_editMessage
                || r instanceof TLRPC.TL_messages_sendReaction
                || r instanceof TLRPC.TL_messages_sendPaidReaction
                || r instanceof TLRPC.TL_messages_sendVote
                || r instanceof TLRPC.TL_messages_sendScreenshotNotification
                || r instanceof TLRPC.TL_messages_sendEncrypted
                || r instanceof TLRPC.TL_messages_sendEncryptedFile
                || r instanceof TLRPC.TL_messages_sendEncryptedService
                || r instanceof TLRPC.TL_messages_startBot
                || r instanceof TLRPC.TL_messages_deleteMessages
                || r instanceof TLRPC.TL_channels_deleteMessages
                || r instanceof TLRPC.TL_messages_sendQuickReplyMessages
                || r instanceof TLRPC.TL_messages_sendWebViewData
                || r instanceof TLRPC.TL_messages_sendBotRequestedPeer
                || r instanceof TLRPC.TL_messages_saveDraft
                || r instanceof TL_stories.TL_stories_sendStory
                || r instanceof TL_stories.TL_stories_sendReaction;
    }

    private static final Runnable[] offlineRunnables = new Runnable[N];
    private static final long[] lastResumeSeen = new long[N];

    /**
     * Called (any thread) when an activity request was answered: while Ghost keeps the account offline, send
     * offline=true once things settle (debounced, so a burst of sends costs one request), then once more a bit later
     * in case the server processed a slow send after the first one.
     */
    public static void afterActivity(int account) {
        if (!valid(account) || !isOffline(account)) {
            return;
        }
        AndroidUtilities.runOnUIThread(() -> {
            Runnable r = offlineRunnables[account];
            if (r != null) {
                AndroidUtilities.cancelRunOnUIThread(r);
            }
            r = () -> {
                offlineRunnables[account] = null;
                if (isOffline(account)) {
                    sendOffline(account);
                    AndroidUtilities.runOnUIThread(() -> {
                        if (isOffline(account) && offlineRunnables[account] == null) {
                            sendOffline(account);
                        }
                    }, 4000);
                }
            };
            offlineRunnables[account] = r;
            AndroidUtilities.runOnUIThread(r, 600);
        });
    }

    /** Called from MessagesController.updateTimerProc (stage queue, every second): offline=true on every foreground. */
    public static void onTimerTick(int account) {
        if (!valid(account)) {
            return;
        }
        final long resumed = ApplicationLoader.mainInterfacePausedStageQueueTime;
        if (resumed != 0 && resumed != lastResumeSeen[account]) {
            lastResumeSeen[account] = resumed;
            if (isOffline(account)) {
                sendOffline(account);
            }
        } else if (resumed == 0) {
            lastResumeSeen[account] = 0;
        }
    }

    private static void sendOffline(int account) {
        try {
            if (!UserConfig.getInstance(account).isClientActivated()) {
                return;
            }
            final TL_account.updateStatus req = new TL_account.updateStatus();
            req.offline = true;
            ConnectionsManager.getInstance(account).sendRequest(req, null);
        } catch (Throwable ignore) {
        }
    }

    /** "Send read receipt when I reply": marks the chat read on the server when the user sends a message there. */
    public static void onOutgoingMessage(int account, long dialogId) {
        if (dialogId == 0 || !hidesReads(account) || !get(account, READ_ON_REPLY) || DialogObject.isEncryptedDialog(dialogId)) {
            return;
        }
        // read the newest server message id now: once sendMessage runs, top_message points at the new local (pending) message
        final int maxId;
        try {
            final TLRPC.Dialog dialog = MessagesController.getInstance(account).dialogs_dict.get(dialogId);
            maxId = dialog != null ? dialog.top_message : 0;
        } catch (Throwable e) {
            return;
        }
        if (maxId <= 0) {
            return;
        }
        AndroidUtilities.runOnUIThread(() -> {
            try {
                final MessagesController mc = MessagesController.getInstance(account);
                final TLObject req;
                if (DialogObject.isChatDialog(dialogId) && org.telegram.messenger.ChatObject.isChannel(mc.getChat(-dialogId))) {
                    final TLRPC.TL_channels_readHistory r = new TLRPC.TL_channels_readHistory();
                    r.channel = mc.getInputChannel(-dialogId);
                    r.max_id = maxId;
                    req = r;
                } else {
                    final TLRPC.TL_messages_readHistory r = new TLRPC.TL_messages_readHistory();
                    r.peer = mc.getInputPeer(dialogId);
                    r.max_id = maxId;
                    req = r;
                }
                allowOnce.add(req);
                ConnectionsManager.getInstance(account).sendRequest(req, null);
            } catch (Throwable ignore) {
            }
        });
    }
}
