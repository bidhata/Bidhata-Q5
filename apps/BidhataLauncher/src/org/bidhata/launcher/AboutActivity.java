package org.bidhata.launcher;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.Intent;
import android.net.Uri;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.format.Formatter;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/** About: what this player runs, and where the project lives. */
public class AboutActivity extends Activity {

    private static final String PROJECT = "https://github.com/bidhata/Bidhata-Q5";

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout col = Rows.page(this);
        col.addView(Rows.title(this, getString(R.string.hub_about)));

        TextView name = new TextView(this);
        String v = Updater.installed();
        name.setText(v.isEmpty() ? "Bidhata-Q5" : "Bidhata-Q5 " + v);
        name.setTextColor(getColor(R.color.accent));
        name.setTextSize(22);
        name.setTypeface(android.graphics.Typeface.SERIF);
        col.addView(name);
        TextView tag = new TextView(this);
        tag.setText(R.string.about_tagline);
        tag.setTextColor(getColor(R.color.text_dim));
        tag.setTextSize(13);
        tag.setPadding(0, Rows.dp(this, 2), 0, Rows.dp(this, 6));
        col.addView(tag);

        col.addView(Rows.row(this, getString(R.string.about_updates), null, go(new Intent(this, PowerActivity.class))));
        col.addView(Rows.row(this, getString(R.string.about_project), PROJECT.replace("https://", ""),
                go(new Intent(Intent.ACTION_VIEW, Uri.parse(PROJECT)))));

        col.addView(Rows.heading(this, getString(R.string.about_player)));
        ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
        ((ActivityManager) getSystemService(ACTIVITY_SERVICE)).getMemoryInfo(mi);
        info(col, R.string.about_device, "TIMMKOO Q5 · MediaTek MT6582 · " + Formatter.formatShortFileSize(this, mi.totalMem) + " RAM");
        info(col, R.string.about_android, Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")");
        info(col, R.string.about_kernel, System.getProperty("os.version", "?"));
        info(col, R.string.about_build, Build.DISPLAY);
        WifiInfo w = ((WifiManager) getSystemService(WIFI_SERVICE)).getConnectionInfo();
        if (w != null && w.getIpAddress() != 0) {
            info(col, R.string.about_ip, Formatter.formatIpAddress(w.getIpAddress()));
        }
        info(col, R.string.about_wifi_mac, w != null ? w.getMacAddress() : "?");

        col.addView(Rows.heading(this, getString(R.string.hub_more_heading)));
        col.addView(Rows.row(this, getString(R.string.setup_again), getString(R.string.setup_again_sub),
                go(new Intent(this, SetupActivity.class).putExtra(SetupActivity.EXTRA_AGAIN, true))));
        col.addView(Rows.row(this, getString(R.string.about_android_details), getString(R.string.about_android_details_sub),
                go(new Intent(Settings.ACTION_DEVICE_INFO_SETTINGS).setPackage("com.android.settings"))));

        TextView made = new TextView(this);
        made.setText(R.string.about_made_by);
        made.setTextColor(getColor(R.color.text_dim));
        made.setTextSize(12);
        made.setGravity(Gravity.CENTER_HORIZONTAL);
        made.setPadding(0, Rows.dp(this, 18), 0, 0);
        col.addView(made);
    }

    private void info(LinearLayout col, int label, String value) {
        View r = Rows.row(this, getString(label), value, null);
        r.setMinimumHeight(Rows.dp(this, 48));
        // long-press copies, handy for the IP and MAC
        final String copy = value;
        r.setOnLongClickListener(new View.OnLongClickListener() {
            @Override public boolean onLongClick(View v) {
                ((android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE))
                        .setPrimaryClip(android.content.ClipData.newPlainText("about", copy));
                android.widget.Toast.makeText(AboutActivity.this, R.string.copied, android.widget.Toast.LENGTH_SHORT).show();
                return true;
            }
        });
        col.addView(r);
    }

    private View.OnClickListener go(final Intent i) {
        return new View.OnClickListener() {
            @Override public void onClick(View v) {
                try { startActivity(i); } catch (RuntimeException e) { /* no browser: nothing to open */ }
            }
        };
    }
}
