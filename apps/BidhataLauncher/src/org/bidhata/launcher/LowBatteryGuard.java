package org.bidhata.launcher;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.os.Handler;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;

/**
 * Warns from the battery voltage when the battery is nearly empty, and turns the player off
 * cleanly when it is empty.
 *
 * The percentage cannot be trusted for this: the kernel's software fuel gauge moves its
 * reported value by at most 1% per update and the shown value follows at 1% per 70 s, so
 * after a long sleep it can read tens of points too high and then fall quickly. The battery
 * voltage (the battery driver's 5-minute average, so short load peaks do not count) is the
 * real measure. Thresholds, from the kernel's 25 C ZCV tables for this battery:
 * 3.55 V = about 15% left, 3.47 V = 2-4% left, 3.42 V = empty (the kernel itself counts the
 * percentage down to 0 below 3.45 V and Android then shuts down; this is the safety net).
 *
 * Runs only on battery and adds no wakeups of its own: it checks whenever the battery driver
 * reports (every 10 s while awake, and after each wakeup), when the screen comes on, and once a
 * minute while awake. The off step needs the voltage at or below OFF_MV for a full minute.
 *
 * Test hook: debug.bidhata.lowbatt=<mV> (not persistent) makes it act as if on battery with the
 * voltage that many mV lower. Clearing it behaves like plugging the charger in.
 */
final class LowBatteryGuard {

    private static final String TAG = "BidhataLowBatt";
    static final String ID = "low_battery";

    /** Battery voltage in mV (battery driver average). */
    static final String VBAT = "/sys/class/power_supply/battery/batt_vol";
    private static final String TEST_PROP = "debug.bidhata.lowbatt";

    static final int WARN_MV = 3550;
    static final int FINAL_MV = 3470;
    static final int OFF_MV = 3420;
    /** How long the voltage must stay at or below OFF_MV before turning off. */
    private static final long OFF_AFTER_MS = 60000;
    private static final long POLL_MS = 60000;
    private static final long OFF_DELAY_MS = 15000;
    private static final int NOTE_ID = 0x1b0;

    private final Context ctx;
    // sysfs reads off the main thread; all state below lives on this thread
    private final Handler handler;
    private boolean unplugged;
    /** 0 = nothing shown, 1 = low warning shown, 2 = final warning shown, 3 = turning off. */
    private int stage;
    /** elapsedRealtime (counts sleep) of the first reading at or below OFF_MV, 0 = none. */
    private long lowSince;

    private LowBatteryGuard(Context ctx) {
        this.ctx = ctx;
        android.os.HandlerThread t = new android.os.HandlerThread("bidhata-lowbatt");
        t.start();
        handler = new Handler(t.getLooper());
    }

    static final Module MODULE = new Module() {
        private LowBatteryGuard g;
        private BroadcastReceiver r;
        @Override public String id() { return ID; }
        @Override public int title() { return R.string.mod_lowbatt; }
        @Override public int summary() { return R.string.mod_lowbatt_hint; }
        @Override public void start(Context app) {
            final LowBatteryGuard guard = new LowBatteryGuard(app);
            g = guard;
            r = new BroadcastReceiver() {
                @Override public void onReceive(Context c, Intent i) {
                    final Boolean battery = Intent.ACTION_BATTERY_CHANGED.equals(i.getAction())
                            ? i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) == 0 : null;
                    guard.handler.post(new Runnable() {
                        @Override public void run() {
                            if (battery != null) guard.unplugged = battery;
                            guard.check();
                        }
                    });
                }
            };
            IntentFilter f = new IntentFilter(Intent.ACTION_BATTERY_CHANGED);
            f.addAction(Intent.ACTION_SCREEN_ON);
            // the sticky BATTERY_CHANGED arrives at once and sets the starting state
            app.registerReceiver(r, f);
            guard.handler.postDelayed(guard.poll, POLL_MS);
        }
        @Override public void stop(Context app) {
            if (r != null) app.unregisterReceiver(r);
            r = null;
            if (g != null) g.quit();
            g = null;
        }
    };

    private void quit() {
        handler.post(new Runnable() {
            @Override public void run() {
                handler.removeCallbacksAndMessages(null);
                clear();
                handler.getLooper().quitSafely();
            }
        });
    }

    private final Runnable poll = new Runnable() {
        @Override public void run() {
            check();
            handler.postDelayed(this, POLL_MS);
        }
    };

    /** mV to subtract for a test run, 0 = normal operation. */
    private static int testOffset() {
        try {
            String v = Root.sysprop(TEST_PROP);
            return v.isEmpty() ? 0 : Math.max(0, Integer.parseInt(v.trim()));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private void check() {
        int test = testOffset();
        if (!unplugged && test == 0) {
            clear();
            return;
        }
        if (stage == 3) return;
        int mv = ChargerGuard.readInt(VBAT);
        if (mv <= 0) return;
        mv -= test;
        long now = SystemClock.elapsedRealtime();
        if (mv <= OFF_MV) {
            if (lowSince == 0) lowSince = now;
            if (now - lowSince >= OFF_AFTER_MS) {
                stage = 3;
                Log.w(TAG, "battery " + mv + " mV: empty, turning off in " + OFF_DELAY_MS / 1000 + " s");
                notify(R.string.lowbatt_off_title, ctx.getString(R.string.lowbatt_off_text));
                handler.postDelayed(turnOff, OFF_DELAY_MS);
                return;
            }
        } else {
            lowSince = 0;
        }
        if (mv <= FINAL_MV && stage < 2) {
            stage = 2;
            Log.w(TAG, "battery " + mv + " mV: final warning");
            notify(R.string.lowbatt_final_title, ctx.getString(R.string.lowbatt_final_text, mv / 1000f));
        } else if (mv <= WARN_MV && stage < 1) {
            stage = 1;
            Log.w(TAG, "battery " + mv + " mV: low warning");
            notify(R.string.lowbatt_warn_title, ctx.getString(R.string.lowbatt_warn_text, mv / 1000f));
        }
    }

    private final Runnable turnOff = new Runnable() {
        @Override public void run() {
            // a charger that came in during the delay has already cleared the stage
            if (stage != 3 || (!unplugged && testOffset() == 0)) return;
            Log.w(TAG, "turning off: battery empty");
            Intent shut = new Intent("android.intent.action.ACTION_REQUEST_SHUTDOWN");
            shut.putExtra("android.intent.extra.KEY_CONFIRM", false);
            shut.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(shut);
        }
    };

    private void clear() {
        handler.removeCallbacks(turnOff);
        if (stage != 0) {
            ((NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE)).cancel(NOTE_ID);
            Log.i(TAG, "charger connected: warning cleared");
        }
        stage = 0;
        lowSince = 0;
    }

    @SuppressWarnings("deprecation")
    private void notify(int title, String text) {
        PendingIntent open = PendingIntent.getActivity(ctx, 0,
                new Intent(ctx, BatteryActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), 0);
        Notification n = new Notification.Builder(ctx)
                .setSmallIcon(android.R.drawable.stat_sys_warning)
                .setContentTitle(ctx.getString(title))
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setPriority(Notification.PRIORITY_MAX)
                .setCategory(Notification.CATEGORY_ALARM)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setDefaults(Notification.DEFAULT_ALL)
                .setOngoing(true)
                .setContentIntent(open)
                .build();
        ((NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE)).notify(NOTE_ID, n);
        // light the screen so the warning is seen
        PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
        PowerManager.WakeLock wl = pm.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK
                | PowerManager.ACQUIRE_CAUSES_WAKEUP, TAG);
        wl.acquire(10000);
    }
}
