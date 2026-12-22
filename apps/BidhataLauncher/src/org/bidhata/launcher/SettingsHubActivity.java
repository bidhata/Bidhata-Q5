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
    private android.os.AsyncTask<Void, Void, String[]> summaries;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout col = Rows.page(this);
        col.addView(Rows.title(this, getString(R.string.hub_title)));
        wifi = add(col, R.string.hub_wifi, WifiActivity.class);
        bt = add(col, R.string.hub_bt, BluetoothActivity.class);
        display = add(col, R.string.hub_display, DisplayActivity.class);
        Rows.setSub(add(col, R.string.sound, SoundActivity.class), getString(R.string.hub_sound_sub));
        battery = add(col, R.string.hub_battery, BatteryActivity.class);
        storage = add(col, R.string.hub_storage, StorageActivity.class);
        add(col, R.string.power_title, PowerActivity.class);
        add(col, R.string.hub_date, DateTimeActivity.class);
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
        // Show the menu immediately. Even statfs and the radio service calls can block on a Q5.
        final android.content.Context c = getApplicationContext();
        summaries = new android.os.AsyncTask<Void, Void, String[]>() {
            @Override protected String[] doInBackground(Void... unused) {
                return new String[] { WifiActivity.summary(c), BluetoothActivity.summary(c),
                        DisplayActivity.summary(c), BatteryActivity.summary(c), StorageActivity.summary(c) };
            }
            @Override protected void onPostExecute(String[] s) {
                Rows.setSub(wifi, s[0]); Rows.setSub(bt, s[1]); Rows.setSub(display, s[2]);
                Rows.setSub(battery, s[3]); Rows.setSub(storage, s[4]);
            }
        }.execute();
    }

    @Override
    protected void onPause() {
        summaries.cancel(false);
        super.onPause();
    }

    private View add(LinearLayout col, int label, final Class<?> page) {
        View r = Rows.row(this, getString(label), null, new View.OnClickListener() {
            @Override public void onClick(View v) { startActivity(new Intent(SettingsHubActivity.this, page)); }
        });
        col.addView(r);
        return r;
    }
}
