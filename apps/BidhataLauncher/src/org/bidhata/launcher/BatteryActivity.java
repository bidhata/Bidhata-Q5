package org.bidhata.launcher;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.os.Bundle;
import android.os.PowerManager;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

/** Battery: level, time left, charging, health, and battery saver. */
public class BatteryActivity extends Activity {

    private TextView big, state;
    private View left, health;
    private Switch saver;
    private boolean bound, plugged;

    static String summary(Context c) {
        Intent i = c.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (i == null) return null;
        int pct = pct(i);
        String est = BatteryEstimate.text(c, pct);
        return est != null ? pct + "% · " + est : pct + "%";
    }

    private static int pct(Intent i) {
        int scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
        return i.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) * 100 / Math.max(scale, 1);
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout col = Rows.page(this);
        col.addView(Rows.title(this, getString(R.string.hub_battery)));

        big = new TextView(this);
        big.setTextColor(getColor(R.color.text));
        big.setTextSize(56);
        big.setTypeface(android.graphics.Typeface.SERIF);
        big.setGravity(Gravity.CENTER_HORIZONTAL);
        col.addView(big);
        state = new TextView(this);
        state.setTextColor(getColor(R.color.text_dim));
        state.setTextSize(14);
        state.setGravity(Gravity.CENTER_HORIZONTAL);
        state.setPadding(0, 0, 0, Rows.dp(this, 8));
        col.addView(state);

        left = Rows.row(this, getString(R.string.batt_time_left), null, null);
        col.addView(left);
        health = Rows.row(this, getString(R.string.batt_health), null, null);
        col.addView(health);

        saver = Rows.toggle(this, getString(R.string.batt_saver));
        saver.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton v, boolean on) {
                PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
                if (on == pm.isPowerSaveMode()) return;
                try {
                    // hidden on Android 6; the launcher holds DEVICE_POWER as a platform app
                    PowerManager.class.getMethod("setPowerSaveMode", boolean.class).invoke(pm, on);
                } catch (Exception e) {
                    Log.w("BidhataBattery", "battery saver", e);
                }
            }
        });
        col.addView(saver);
        TextView note = new TextView(this);
        note.setText(R.string.batt_saver_note);
        note.setTextColor(getColor(R.color.text_dim));
        note.setTextSize(12);
        note.setPadding(Rows.dp(this, 4), Rows.dp(this, 6), 0, 0);
        col.addView(note);

        col.addView(Rows.row(this, getString(R.string.batt_usage), getString(R.string.batt_usage_sub), new View.OnClickListener() {
            @Override public void onClick(View v) {
                startActivity(new Intent(Intent.ACTION_POWER_USAGE_SUMMARY).setPackage("com.android.settings"));
            }
        }));
    }

    private final BroadcastReceiver changes = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            if (Intent.ACTION_BATTERY_CHANGED.equals(i.getAction())) show(i);
            else showSaver();
        }
    };

    @Override
    protected void onResume() {
        super.onResume();
        IntentFilter f = new IntentFilter(Intent.ACTION_BATTERY_CHANGED);
        f.addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED);
        Intent sticky = registerReceiver(changes, f);
        bound = true;
        if (sticky != null) show(sticky);
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (bound) unregisterReceiver(changes);
        bound = false;
    }

    private void show(Intent i) {
        int pct = pct(i);
        int plug = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0);
        plugged = plug != 0;
        boolean full = i.getIntExtra(BatteryManager.EXTRA_STATUS, 0) == BatteryManager.BATTERY_STATUS_FULL || pct >= 100;
        big.setText(pct + "%");
        // plugged state, not status: this player reports "Not charging" while on battery
        state.setText(!plugged ? getString(R.string.batt_on_battery)
                : full ? getString(R.string.batt_full)
                : plug == BatteryManager.BATTERY_PLUGGED_AC ? getString(R.string.batt_charging_ac)
                : getString(R.string.batt_charging_usb));

        String est = BatteryEstimate.text(this, pct);
        Rows.setSub(left, plugged ? getString(R.string.batt_left_plugged)
                : est != null ? est : getString(R.string.batt_left_learning));

        float temp = i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10f;
        float volt = i.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) / 1000f;
        int h = i.getIntExtra(BatteryManager.EXTRA_HEALTH, BatteryManager.BATTERY_HEALTH_UNKNOWN);
        String hs = h == BatteryManager.BATTERY_HEALTH_GOOD ? getString(R.string.batt_good)
                : h == BatteryManager.BATTERY_HEALTH_OVERHEAT ? getString(R.string.batt_hot)
                : h == BatteryManager.BATTERY_HEALTH_COLD ? getString(R.string.batt_cold)
                : getString(R.string.batt_unknown);
        // this player's healthd passes no voltage (0): leave it out rather than show "0.00 V"
        Rows.setSub(health, volt > 0 ? getString(R.string.batt_health_sub, hs, temp, volt)
                : getString(R.string.batt_health_sub_nov, hs, temp));
        showSaver();
    }

    private void showSaver() {
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        saver.setChecked(pm.isPowerSaveMode());
        // Android switches battery saver off while charging and refuses to turn it on
        saver.setEnabled(!plugged);
    }
}
