/*
 * iGram — fires message reminders and re-arms them after a reboot or an app update. GPL-3.0 (see LICENSE).
 */
package ply.igram.reminder;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public class IGramReminderReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) {
            return;
        }
        final String action = intent.getAction();
        try {
            if (IGramReminders.ACTION_REMIND.equals(action)) {
                IGramReminders.fire(context, intent.getIntExtra(IGramReminders.EXTRA_ID, 0));
            } else if (Intent.ACTION_BOOT_COMPLETED.equals(action) || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
                IGramReminders.rearmAll();
            }
        } catch (Throwable ignore) {
        }
    }
}
