/*
 * iGram — Guest mode: hand the phone to someone and show them only the chats you picked. GPL-3.0 (see LICENSE).
 *
 * Per account. While it is on:
 *  - every chats list (main list, folders, forward / share pickers) shows only the allowed chats
 *    (DialogsActivity.getDialogsArray), so the archive row, other chats and the Trash disappear;
 *  - a chat that is not allowed can't be opened from anywhere (ChatActivity.onFragmentCreate);
 *  - Settings can't be opened or changed (SettingsActivity.onClick) and the chats ⋮ menu only offers "Exit guest mode".
 * Leaving it asks for the phone's biometrics or screen lock (BiometricPrompt, BIOMETRIC_WEAK | DEVICE_CREDENTIAL).
 * TODO(wt-glass): GlassAlert / NeoToast instead of AlertDialog / Toast.
 */
package ply.igram.guest;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.biometric.BiometricManager;
import androidx.biometric.BiometricPrompt;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.FragmentActivity;

import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;

public final class IGramGuest {

    private static final int N = UserConfig.MAX_ACCOUNT_COUNT;
    private static final boolean[] loaded = new boolean[N];
    private static final boolean[] active = new boolean[N];
    @SuppressWarnings("unchecked")
    private static final HashSet<Long>[] allowed = new HashSet[N];

    private IGramGuest() {
    }

    private static SharedPreferences prefs() {
        return ApplicationLoader.applicationContext.getSharedPreferences("igram_guest", Context.MODE_PRIVATE);
    }

    private static boolean valid(int account) {
        return account >= 0 && account < N;
    }

    private static synchronized void ensure(int account) {
        if (loaded[account]) {
            return;
        }
        final HashSet<Long> set = new HashSet<>();
        try {
            final SharedPreferences p = prefs();
            active[account] = p.getBoolean("active_" + account, false);
            final Set<String> ids = p.getStringSet("chats_" + account, null);
            if (ids != null) {
                for (String id : ids) {
                    try {
                        set.add(Long.parseLong(id));
                    } catch (NumberFormatException ignore) {
                    }
                }
            }
        } catch (Throwable ignore) {
        }
        allowed[account] = set;
        loaded[account] = true;
    }

    public static boolean isActive(int account) {
        if (!valid(account)) {
            return false;
        }
        ensure(account);
        return active[account];
    }

    /** True when Guest mode is on and this dialog is not one of the allowed chats. */
    public static boolean blocks(int account, long dialogId) {
        if (!isActive(account)) {
            return false;
        }
        synchronized (IGramGuest.class) {
            return !allowed[account].contains(dialogId);
        }
    }

    public static ArrayList<Long> getAllowed(int account) {
        if (!valid(account)) {
            return new ArrayList<>();
        }
        ensure(account);
        synchronized (IGramGuest.class) {
            return new ArrayList<>(allowed[account]);
        }
    }

    public static int getAllowedCount(int account) {
        if (!valid(account)) {
            return 0;
        }
        ensure(account);
        synchronized (IGramGuest.class) {
            return allowed[account].size();
        }
    }

    public static void setAllowed(int account, ArrayList<Long> ids) {
        if (!valid(account)) {
            return;
        }
        ensure(account);
        final HashSet<String> out = new HashSet<>();
        synchronized (IGramGuest.class) {
            allowed[account].clear();
            if (ids != null) {
                for (Long id : ids) {
                    if (id != null && id != 0) {
                        allowed[account].add(id);
                        out.add(String.valueOf(id));
                    }
                }
            }
        }
        prefs().edit().putStringSet("chats_" + account, out).apply();
        if (isActive(account)) {
            reloadLists(account);
        }
    }

    private static void setActive(int account, boolean value) {
        ensure(account);
        active[account] = value;
        prefs().edit().putBoolean("active_" + account, value).apply();
        reloadLists(account);
    }

    private static void reloadLists(int account) {
        try {
            NotificationCenter.getInstance(account).postNotificationName(NotificationCenter.dialogsNeedReload);
        } catch (Throwable ignore) {
        }
    }

    /** The chats list a guest may see: only the allowed dialogs, in their usual order. */
    public static ArrayList<TLRPC.Dialog> filter(int account, ArrayList<TLRPC.Dialog> source) {
        final ArrayList<TLRPC.Dialog> out = new ArrayList<>();
        if (source == null) {
            return out;
        }
        synchronized (IGramGuest.class) {
            final HashSet<Long> set = allowed[account];
            for (int i = 0, n = source.size(); i < n; i++) {
                final TLRPC.Dialog d = source.get(i);
                if (d != null && set.contains(d.id)) {
                    out.add(d);
                }
            }
        }
        return out;
    }

    public static void toastBlocked(Context context) {
        try {
            Toast.makeText(context != null ? context : ApplicationLoader.applicationContext,
                    LocaleController.getString(R.string.IG_GuestBlocked), Toast.LENGTH_SHORT).show(); // TODO(wt-glass): NeoToast
        } catch (Throwable ignore) {
        }
    }

    /** Asks, then turns Guest mode on. Without allowed chats it only explains how to pick them. */
    public static void confirmEnter(BaseFragment fragment, Runnable pickChats) {
        if (fragment == null || fragment.getParentActivity() == null) {
            return;
        }
        final int account = fragment.getCurrentAccount();
        final AlertDialog.Builder builder = new AlertDialog.Builder(fragment.getParentActivity(), fragment.getResourceProvider());
        builder.setTitle(LocaleController.getString(R.string.IG_GuestMode));
        if (getAllowedCount(account) == 0) {
            builder.setMessage(LocaleController.getString(R.string.IG_GuestNoChats));
            if (pickChats != null) {
                builder.setPositiveButton(LocaleController.getString(R.string.IG_GuestPickChats), (d, w) -> pickChats.run());
            }
            builder.setNegativeButton(LocaleController.getString(R.string.Cancel), null);
        } else {
            builder.setMessage(LocaleController.formatString(R.string.IG_GuestConfirmText, getAllowedCount(account)));
            builder.setPositiveButton(LocaleController.getString(R.string.IG_GuestTurnOn), (d, w) -> {
                setActive(account, true);
                if (!(fragment instanceof org.telegram.ui.DialogsActivity)) {
                    fragment.finishFragment(); // leave the settings screen the owner turned it on from
                }
                try {
                    Toast.makeText(fragment.getParentActivity(), LocaleController.getString(R.string.IG_GuestOn), Toast.LENGTH_SHORT).show();
                } catch (Throwable ignore) {
                }
            });
            builder.setNegativeButton(LocaleController.getString(R.string.Cancel), null);
        }
        fragment.showDialog(builder.create());
    }

    /** Leaving Guest mode needs the phone's biometrics or screen lock. */
    public static void requestExit(BaseFragment fragment, Runnable done) {
        if (fragment == null) {
            return;
        }
        final Activity activity = fragment.getParentActivity();
        final int account = fragment.getCurrentAccount();
        if (!(activity instanceof FragmentActivity)) {
            return;
        }
        final Runnable exit = () -> {
            setActive(account, false);
            try {
                Toast.makeText(activity, LocaleController.getString(R.string.IG_GuestOff), Toast.LENGTH_SHORT).show();
            } catch (Throwable ignore) {
            }
            if (done != null) {
                done.run();
            }
        };
        final int authenticators = BiometricManager.Authenticators.BIOMETRIC_WEAK | BiometricManager.Authenticators.DEVICE_CREDENTIAL;
        int can;
        try {
            can = BiometricManager.from(activity).canAuthenticate(authenticators);
        } catch (Throwable e) {
            can = BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE;
        }
        if (can != BiometricManager.BIOMETRIC_SUCCESS) {
            // no screen lock on this phone: nothing to check against, so just confirm
            final AlertDialog.Builder builder = new AlertDialog.Builder(activity, fragment.getResourceProvider());
            builder.setTitle(LocaleController.getString(R.string.IG_GuestExit));
            builder.setMessage(LocaleController.getString(R.string.IG_GuestNoLock));
            builder.setPositiveButton(LocaleController.getString(R.string.IG_GuestExit), (d, w) -> exit.run());
            builder.setNegativeButton(LocaleController.getString(R.string.Cancel), null);
            fragment.showDialog(builder.create());
            return;
        }
        try {
            final BiometricPrompt prompt = new BiometricPrompt((FragmentActivity) activity, ContextCompat.getMainExecutor(activity), new BiometricPrompt.AuthenticationCallback() {
                @Override
                public void onAuthenticationSucceeded(@NonNull BiometricPrompt.AuthenticationResult result) {
                    exit.run();
                }
            });
            final BiometricPrompt.PromptInfo info = new BiometricPrompt.PromptInfo.Builder()
                    .setTitle(LocaleController.getString(R.string.IG_GuestExit))
                    .setSubtitle(LocaleController.getString(R.string.IG_GuestExitSubtitle))
                    .setAllowedAuthenticators(authenticators)
                    .setConfirmationRequired(false)
                    .build();
            prompt.authenticate(info);
        } catch (Throwable e) {
            toastBlocked(activity);
        }
    }
}
