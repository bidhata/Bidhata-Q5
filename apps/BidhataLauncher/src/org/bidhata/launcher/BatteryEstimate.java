package org.bidhata.launcher;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.BatteryManager;
import android.os.SystemClock;

/**
 * Time left on battery, learned from this player's own use: the average % per hour since the
 * cable came out. Shown only once enough has happened to be honest (at least 3% used over at
 * least 30 minutes); before that, nothing. Plugged in (USB or charger) starts a new session.
 */
final class BatteryEstimate {

    private static final String PREFS = "battery_estimate";
    private static final int MIN_DROP = 3;
    private static final long MIN_MS = 30 * 60000L;

    private BatteryEstimate() { }

    static final Module MODULE = new Module() {
        private BroadcastReceiver r;
        @Override public String id() { return "battery_estimate"; }
        @Override public int title() { return R.string.mod_battery; }
        @Override public int summary() { return R.string.mod_battery_hint; }
        @Override public void start(final Context app) {
            r = new BroadcastReceiver() {
                @Override public void onReceive(Context c, Intent i) { update(c, i); }
            };
            app.registerReceiver(r, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        }
        @Override public void stop(Context app) {
            if (r != null) app.unregisterReceiver(r);
            r = null;
        }
    };

    private static void update(Context c, Intent i) {
        int level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
        // plugged state, not "status": this player says "Not charging" while running on battery
        boolean plugged = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0;
        if (level < 0 || scale <= 0) return;
        int pct = level * 100 / scale;
        SharedPreferences p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        long now = SystemClock.elapsedRealtime();
        if (plugged) {
            if (p.contains("start_ms")) p.edit().remove("start_ms").remove("start_pct").apply();
            return;
        }
        // a new session after unplugging, or after a reboot (elapsed time starts again at 0)
        long start = p.getLong("start_ms", -1);
        if (start < 0 || start > now) {
            p.edit().putLong("start_ms", now).putInt("start_pct", pct).apply();
        }
        p.edit().putInt("now_pct", pct).putLong("now_ms", now).apply();
    }

    /** "about 14 h left", or null when there isn't enough to go on yet (or plugged in). */
    static String text(Context c, int pct) {
        if (!Modules.isEnabled(c, "battery_estimate")) return null;
        SharedPreferences p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        long start = p.getLong("start_ms", -1);
        if (start < 0) return null;
        long ms = SystemClock.elapsedRealtime() - start;
        int used = p.getInt("start_pct", pct) - pct;
        if (used < MIN_DROP || ms < MIN_MS) return null;
        double hoursLeft = pct / (used / (ms / 3600000.0));
        if (hoursLeft >= 1.5) return c.getString(R.string.batt_left_h, (int) Math.round(hoursLeft));
        return c.getString(R.string.batt_left_min, (int) Math.round(hoursLeft * 60));
    }
}
