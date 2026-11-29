package org.bidhata.launcher;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Handler;
import android.os.PowerManager;
import android.util.Log;

import java.io.BufferedReader;
import java.io.FileReader;

/**
 * Warns when a charger delivers too much voltage. USB power is 5 V; the kernel already stops
 * charging above its limit (~6.5 V), but says nothing. This watches the charger voltage the
 * battery driver measures, only while something is plugged in, and raises a loud notification
 * (screen on) asking to unplug. Software cannot block the voltage itself: unplugging can.
 *
 * Also the source of the live charger readings on the Battery page, and the charging current
 * limit (applied by the root helper, persist.bidhata.chargecap).
 */
final class ChargerGuard {

    private static final String TAG = "BidhataCharger";
    static final String ID = "charger_guard";

    /** Charger voltage in mV (battery driver ADC). */
    static final String VCHG = "/sys/devices/platform/battery/ADC_Charger_Voltage";
    /** Current into / out of the battery in mA (absolute value). */
    static final String ICHG = "/sys/class/power_supply/battery/BatteryAverageCurrent";
    /** Battery driver warnings; bit 0 = charger over voltage. */
    static final String NOTIFY = "/sys/devices/platform/mt-battery/BatteryNotify";

    /** Above this a charger is no longer a clean 5 V supply (USB allows up to 5.5 V). */
    static final int WARN_MV = 5800;
    private static final long POLL_MS = 3000;
    private static final int NOTE_ID = 0x5ec;

    /** Charging current limits offered on the Battery page, mA; 0 = no limit. */
    static final int[] CAPS = { 0, 500, 1000, 1500 };
    static final int DEFAULT_CAP = 1000;

    /** Charger voltage (mV) while a warning is up, else 0; the lockscreen shows it too. */
    static volatile int warningMv;

    private final Context ctx;
    // sysfs reads every 3 s: keep them off the main thread (they show up as StrictMode hits)
    private final Handler handler;
    private boolean plugged, warned;
    private int highCount;

    private ChargerGuard(Context ctx) {
        this.ctx = ctx;
        android.os.HandlerThread t = new android.os.HandlerThread("bidhata-charger");
        t.start();
        handler = new Handler(t.getLooper());
    }

    static final Module MODULE = new Module() {
        private ChargerGuard g;
        private BroadcastReceiver r;
        @Override public String id() { return ID; }
        @Override public int title() { return R.string.mod_charger; }
        @Override public int summary() { return R.string.mod_charger_hint; }
        @Override public void start(Context app) {
            g = new ChargerGuard(app);
            r = new BroadcastReceiver() {
                @Override public void onReceive(Context c, Intent i) {
                    g.setPlugged(Intent.ACTION_POWER_CONNECTED.equals(i.getAction()));
                }
            };
            IntentFilter f = new IntentFilter(Intent.ACTION_POWER_CONNECTED);
            f.addAction(Intent.ACTION_POWER_DISCONNECTED);
            app.registerReceiver(r, f);
            Intent sticky = app.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            g.setPlugged(sticky != null && sticky.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED, 0) != 0);
        }
        @Override public void stop(Context app) {
            if (r != null) app.unregisterReceiver(r);
            r = null;
            if (g != null) g.stopThread();
            g = null;
        }
    };

    // all state lives on the handler thread; broadcasts arrive on the main thread
    private void setPlugged(final boolean on) {
        handler.post(new Runnable() {
            @Override public void run() { applyPlugged(on); }
        });
    }

    private void applyPlugged(boolean on) {
        plugged = on;
        handler.removeCallbacks(poll);
        if (on) {
            highCount = 0;
            handler.post(poll);
        } else if (warned) {
            ((NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE)).cancel(NOTE_ID);
            warned = false;
            warningMv = 0;
        }
    }

    private void stopThread() {
        setPlugged(false);
        handler.getLooper().quitSafely();
    }

    private final Runnable poll = new Runnable() {
        @Override public void run() {
            if (!plugged) return;
            int mv = readInt(VCHG);
            boolean driverSaysOv = (readInt(NOTIFY) & 1) != 0;
            // two readings in a row: a single ADC sample can spike when the cable goes in
            highCount = (mv >= WARN_MV || driverSaysOv) ? highCount + 1 : 0;
            if (highCount >= 2 && !warned) warn(mv);
            handler.postDelayed(this, POLL_MS);
        }
    };

    @SuppressWarnings("deprecation")
    private void warn(int mv) {
        warned = true;
        warningMv = mv > 0 ? mv : WARN_MV;
        Log.w(TAG, "charger voltage " + mv + " mV: warning the user");
        PendingIntent open = PendingIntent.getActivity(ctx, 0,
                new Intent(ctx, BatteryActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), 0);
        Notification n = new Notification.Builder(ctx)
                .setSmallIcon(android.R.drawable.stat_sys_warning)
                .setContentTitle(ctx.getString(R.string.charger_warn_title))
                .setContentText(ctx.getString(R.string.charger_warn_text, mv / 1000f))
                .setStyle(new Notification.BigTextStyle()
                        .bigText(ctx.getString(R.string.charger_warn_text, mv / 1000f)))
                .setPriority(Notification.PRIORITY_MAX)
                .setCategory(Notification.CATEGORY_ALARM)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setDefaults(Notification.DEFAULT_ALL)
                .setOngoing(true)
                .setContentIntent(open)
                .build();
        ((NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE)).notify(NOTE_ID, n);
        // light the screen so the warning is seen even if the player lies face down
        PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
        PowerManager.WakeLock wl = pm.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK
                | PowerManager.ACQUIRE_CAUSES_WAKEUP, TAG);
        wl.acquire(10000);
    }

    /** Charging current limit in mA, 0 = none. */
    static int cap() {
        String v = Root.sysprop("persist.bidhata.chargecap");
        try {
            return v.isEmpty() ? DEFAULT_CAP : Integer.parseInt(v);
        } catch (NumberFormatException e) {
            return DEFAULT_CAP;
        }
    }

    /** -1 when the value cannot be read. */
    static int readInt(String path) {
        try (BufferedReader r = new BufferedReader(new FileReader(path))) {
            String l = r.readLine();
            return l == null ? -1 : Integer.parseInt(l.trim());
        } catch (Exception e) {
            return -1;
        }
    }
}
