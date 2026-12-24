/*
 * iGram — shake the phone (or, optionally, knock twice on its back) to switch Ghost Mode. GPL-3.0 (see LICENSE).
 *
 * The accelerometer is listened to only while iGram is in the foreground (LaunchActivity onResume / onPause), at
 * SENSOR_DELAY_UI, with no allocation per sample. A shake = 3 strong swings (> 2.5 g) within 0.9 s; a back knock =
 * a short sharp spike on the Z axis while the phone is otherwise still, two of them 120–600 ms apart. After a toggle
 * the detector rests for 1.5 s. Both settings are global (all accounts) and off by default; the toggle acts on the
 * account that is open. Haptic tick + toast confirm it. TODO(wt-glass): NeoToast instead of Toast.
 */
package ply.igram.ghost;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.view.View;
import android.widget.Toast;

import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;

import java.lang.ref.WeakReference;

public final class IGramShake implements SensorEventListener {

    private static final float SHAKE_G = 2.5f;
    private static final long SHAKE_WINDOW_MS = 900;
    private static final int SHAKE_COUNT = 3;
    private static final float KNOCK_Z = 3.2f;        // m/s² above the Z baseline
    private static final float KNOCK_STILL = 1.2f;    // X/Y must stay this calm (m/s²)
    private static final long KNOCK_MIN_GAP_MS = 120;
    private static final long KNOCK_MAX_GAP_MS = 600;
    private static final long COOLDOWN_MS = 1500;

    private static IGramShake instance;

    private SensorManager sensorManager;
    private boolean registered;
    private WeakReference<Activity> activityRef;

    // shake state
    private long shakeWindowStart;
    private int shakeCount;
    private long lastSwing;
    // knock state
    private float zBase = Float.NaN;
    private long lastKnock;
    private long lastSampleTime;
    private long cooldownUntil;

    private IGramShake() {
    }

    private static SharedPreferences prefs() {
        return ApplicationLoader.applicationContext.getSharedPreferences("igram_features", Context.MODE_PRIVATE);
    }

    public static boolean isShakeEnabled() {
        try {
            return prefs().getBoolean("shake_ghost", false);
        } catch (Throwable e) {
            return false;
        }
    }

    public static boolean isBackTapEnabled() {
        try {
            return prefs().getBoolean("backtap_ghost", false);
        } catch (Throwable e) {
            return false;
        }
    }

    public static void setShakeEnabled(Activity activity, boolean value) {
        prefs().edit().putBoolean("shake_ghost", value).apply();
        refresh(activity);
    }

    public static void setBackTapEnabled(Activity activity, boolean value) {
        prefs().edit().putBoolean("backtap_ghost", value).apply();
        refresh(activity);
    }

    private static void refresh(Activity activity) {
        if (isShakeEnabled() || isBackTapEnabled()) {
            if (activity != null) {
                onResume(activity);
            }
        } else {
            onPause();
        }
    }

    /** LaunchActivity.onResume. */
    public static void onResume(Activity activity) {
        if (activity == null || !(isShakeEnabled() || isBackTapEnabled())) {
            onPause();
            return;
        }
        if (instance == null) {
            instance = new IGramShake();
        }
        instance.register(activity);
    }

    /** LaunchActivity.onPause. */
    public static void onPause() {
        if (instance != null) {
            instance.unregister();
        }
    }

    private void register(Activity activity) {
        activityRef = new WeakReference<>(activity);
        if (registered) {
            return;
        }
        try {
            if (sensorManager == null) {
                sensorManager = (SensorManager) ApplicationLoader.applicationContext.getSystemService(Context.SENSOR_SERVICE);
            }
            final Sensor sensor = sensorManager != null ? sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) : null;
            if (sensor == null) {
                return;
            }
            resetState();
            registered = sensorManager.registerListener(this, sensor, SensorManager.SENSOR_DELAY_UI);
        } catch (Throwable ignore) {
            registered = false;
        }
    }

    private void unregister() {
        if (!registered) {
            return;
        }
        try {
            sensorManager.unregisterListener(this);
        } catch (Throwable ignore) {
        }
        registered = false;
    }

    private void resetState() {
        shakeWindowStart = 0;
        shakeCount = 0;
        lastSwing = 0;
        zBase = Float.NaN;
        lastKnock = 0;
        lastSampleTime = 0;
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        final long now = event.timestamp / 1_000_000L;
        if (now < cooldownUntil) {
            return;
        }
        final float x = event.values[0];
        final float y = event.values[1];
        final float z = event.values[2];

        if (isShakeEnabled()) {
            final float g = (float) Math.sqrt(x * x + y * y + z * z) / SensorManager.GRAVITY_EARTH;
            if (g > SHAKE_G) {
                if (now - lastSwing > 80) { // one swing, not several samples of the same swing
                    if (shakeWindowStart == 0 || now - shakeWindowStart > SHAKE_WINDOW_MS) {
                        shakeWindowStart = now;
                        shakeCount = 0;
                    }
                    shakeCount++;
                    lastSwing = now;
                    if (shakeCount >= SHAKE_COUNT) {
                        trigger(now);
                        return;
                    }
                }
            }
        }

        if (isBackTapEnabled()) {
            if (Float.isNaN(zBase) || now - lastSampleTime > 500) {
                zBase = z;
            }
            final float dz = z - zBase;
            // a knock moves the phone along Z only: X/Y barely change between two samples
            final float allowed = KNOCK_STILL + Math.abs(dz) * 0.3f;
            if (Math.abs(dz) > KNOCK_Z && Math.abs(x - lastX) < allowed && Math.abs(y - lastY) < allowed) {
                final long gap = now - lastKnock;
                if (lastKnock != 0 && gap >= KNOCK_MIN_GAP_MS && gap <= KNOCK_MAX_GAP_MS) {
                    lastKnock = 0;
                    trigger(now);
                    return;
                } else if (gap > 80) {
                    lastKnock = now;
                }
            } else {
                zBase = zBase * 0.9f + z * 0.1f; // slow baseline
            }
            lastX = x;
            lastY = y;
        }
        lastSampleTime = now;
    }

    private float lastX, lastY;

    private void trigger(long now) {
        cooldownUntil = now + COOLDOWN_MS;
        shakeWindowStart = 0;
        shakeCount = 0;
        lastKnock = 0;
        final Activity activity = activityRef != null ? activityRef.get() : null;
        if (activity == null || activity.isFinishing()) {
            return;
        }
        activity.runOnUiThread(() -> {
            final int account = UserConfig.selectedAccount;
            if (ply.igram.guest.IGramGuest.isActive(account)) {
                return; // a guest can't switch the owner's Ghost Mode
            }
            final boolean on = IGramGhost.toggle(account);
            try {
                final View root = activity.getWindow() != null ? activity.getWindow().getDecorView() : null;
                ply.igram.design.IGramHaptics.threshold(root);
            } catch (Throwable ignore) {
            }
            try {
                Toast.makeText(activity, LocaleController.getString(on ? R.string.IG_GhostOn : R.string.IG_GhostOff), Toast.LENGTH_SHORT).show();
            } catch (Throwable ignore) {
            }
        });
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {
    }
}
