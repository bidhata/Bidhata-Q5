package org.bidhata.launcher;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.widget.LinearLayout;

/**
 * Bidhata Settings: the settings people actually use on a music player, in the launcher's look.
 * Everything else is one tap away under Advanced (Android's own Settings).
 */
public class SettingsHubActivity extends Activity {

    private View wifi, bt, display, battery, storage;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout col = Rows.page(this);
        col.addView(Rows.title(this, getString(R.string.hub_title)));
        wifi = add(col, R.string.hub_wifi, WifiActivity.class);
        bt = add(col, R.string.hub_bt, BluetoothActivity.class);
        display = add(col, R.string.hub_display, DisplayActivity.class);
        add(col, R.string.sound, SoundActivity.class);
        battery = add(col, R.string.hub_battery, BatteryActivity.class);
        storage = add(col, R.string.hub_storage, StorageActivity.class);
        add(col, R.string.power_title, PowerActivity.class);
        col.addView(Rows.row(this, getString(R.string.hub_date), null, open(Settings.ACTION_DATE_SETTINGS)));
        View about = add(col, R.string.hub_about, AboutActivity.class);
        if (!Updater.installed().isEmpty()) Rows.setSub(about, "Bidhata-Q5 " + Updater.installed());
        col.addView(Rows.heading(this, getString(R.string.hub_more_heading)));
        col.addView(Rows.row(this, getString(R.string.hub_advanced), getString(R.string.hub_advanced_sub), new View.OnClickListener() {
            @Override public void onClick(View v) {
                Intent i = new Intent(Settings.ACTION_SETTINGS).setPackage("com.android.settings");
                startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            }
        }));
    }

    @Override
    protected void onResume() {
        super.onResume();
        Rows.setSub(wifi, WifiActivity.summary(this));
        Rows.setSub(bt, BluetoothActivity.summary(this));
        Rows.setSub(display, DisplayActivity.summary(this));
        Rows.setSub(battery, BatteryActivity.summary(this));
        Rows.setSub(storage, StorageActivity.summary(this));
    }

    private View add(LinearLayout col, int label, final Class<?> page) {
        View r = Rows.row(this, getString(label), null, new View.OnClickListener() {
            @Override public void onClick(View v) { startActivity(new Intent(SettingsHubActivity.this, page)); }
        });
        col.addView(r);
        return r;
    }

    /** For pages Bidhata doesn't draw yet: Android's own screen, explicitly (not our redirects). */
    private View.OnClickListener open(final String action) {
        return new View.OnClickListener() {
            @Override public void onClick(View v) {
                try {
                    startActivity(new Intent(action).setPackage("com.android.settings"));
                } catch (RuntimeException e) {
                    startActivity(new Intent(Settings.ACTION_SETTINGS).setPackage("com.android.settings"));
                }
            }
        };
    }
}
