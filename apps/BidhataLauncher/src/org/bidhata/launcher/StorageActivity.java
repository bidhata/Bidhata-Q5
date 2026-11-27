package org.bidhata.launcher;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.os.Bundle;
import android.os.Environment;
import android.os.StatFs;
import android.os.storage.StorageManager;
import android.provider.Settings;
import android.text.format.Formatter;
import android.util.Log;
import android.view.View;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.Switch;

import java.io.File;
import java.lang.reflect.Method;

/** Storage: internal and SD card space, and whether a PC sees the files when plugged in. */
public class StorageActivity extends Activity {

    private static final String TAG = "BidhataStorage";

    static String summary(Context c) {
        long[] in = space(Environment.getDataDirectory());
        return in == null ? null : c.getString(R.string.storage_free, Formatter.formatShortFileSize(c, in[1]));
    }

    /** {total, free} in bytes, or null if the path can't be read (an SD card being removed). */
    private static long[] space(File f) {
        try {
            StatFs s = new StatFs(f.getPath());
            return new long[] {s.getTotalBytes(), s.getAvailableBytes()};
        } catch (RuntimeException e) {
            return null;
        }
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout col = Rows.page(this);
        col.addView(Rows.title(this, getString(R.string.hub_storage)));

        // internal storage: /sdcard is a view onto /data on this player, so /data is the real number
        col.addView(volume(getString(R.string.storage_internal), Environment.getDataDirectory()));
        for (File sd : removable()) col.addView(volume(getString(R.string.storage_sd), sd));
        col.addView(Rows.row(this, getString(R.string.sd_tools), getString(R.string.sd_tools_sub), new View.OnClickListener() {
            @Override public void onClick(View v) { startActivity(new Intent(StorageActivity.this, SdCardActivity.class)); }
        }));

        col.addView(Rows.heading(this, getString(R.string.storage_usb)));
        final Switch files = Rows.toggle(this, getString(R.string.storage_usb_files));
        files.setChecked(!"false".equals(Root.sysprop("persist.bidhata.usb_files")));
        files.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton v, boolean on) {
                Root.request(on ? "usbfiles:on" : "usbfiles:off");
                unlockNow(on);
            }
        });
        col.addView(files);
        col.addView(Rows.row(this, getString(R.string.storage_more), getString(R.string.storage_more_sub), new View.OnClickListener() {
            @Override public void onClick(View v) {
                startActivity(new Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS).setPackage("com.android.settings"));
            }
        }));
    }

    private View volume(String name, File path) {
        long[] sp = space(path);
        if (sp == null) return Rows.row(this, name, getString(R.string.storage_unavailable), null);
        long used = sp[0] - sp[1];
        View r = Rows.row(this, name, getString(R.string.storage_used,
                Formatter.formatShortFileSize(this, used), Formatter.formatShortFileSize(this, sp[0]),
                Formatter.formatShortFileSize(this, sp[1])), null);
        ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(1000);
        bar.setProgress(sp[0] > 0 ? (int) (used * 1000 / sp[0]) : 0);
        bar.setProgressTintList(ColorStateList.valueOf(getColor(R.color.accent)));
        bar.setPadding(0, Rows.dp(this, 8), 0, 0);
        ((LinearLayout) r).addView(bar);
        return r;
    }

    /** Mounted removable volumes (the SD card). The volume list is hidden API on Android 6. */
    private File[] removable() {
        java.util.List<File> out = new java.util.ArrayList<>();
        try {
            StorageManager sm = (StorageManager) getSystemService(STORAGE_SERVICE);
            Object[] vols = (Object[]) StorageManager.class.getMethod("getVolumeList").invoke(sm);
            for (Object v : vols) {
                Class<?> k = v.getClass();
                if (!(Boolean) k.getMethod("isRemovable").invoke(v)) continue;
                File f = new File((String) k.getMethod("getPath").invoke(v));
                if (Environment.MEDIA_MOUNTED.equals(Environment.getExternalStorageState(f))) out.add(f);
            }
        } catch (Exception e) {
            Log.w(TAG, "volume list", e);
        }
        return out.toArray(new File[0]);
    }

    /** Apply to the cable that is plugged in right now too, not only from the next plug-in. */
    private void unlockNow(boolean on) {
        try {
            Object um = getSystemService(USB_SERVICE);
            Method m = um.getClass().getMethod("setUsbDataUnlocked", boolean.class);
            m.invoke(um, on);
        } catch (Exception e) {
            Log.w(TAG, "usb unlock", e);
        }
    }
}
