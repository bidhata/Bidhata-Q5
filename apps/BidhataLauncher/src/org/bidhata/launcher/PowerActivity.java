package org.bidhata.launcher;

import android.app.Activity;
import android.app.TimePickerDialog;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.View;
import android.widget.CompoundButton;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.TimePicker;

/** More -> Scheduled power: turn the player off and on at set times every day. */
public class PowerActivity extends Activity {

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.activity_power);
        row("off", R.id.pw_off_switch, R.id.pw_off_time, 23, 0);
        row("on", R.id.pw_on_switch, R.id.pw_on_time, 7, 0);
        findViewById(R.id.pw_update).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { checkForUpdate(); }
        });
        findViewById(R.id.pw_modules).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                startActivity(new android.content.Intent(PowerActivity.this, ModulesActivity.class));
            }
        });
        findViewById(R.id.pw_recovery).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { askRecovery(); }
        });
    }

    // ---- one-tap updates (Updater does the work; this is just the conversation) ----

    private void say(CharSequence msg) {
        new android.app.AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setMessage(msg).setPositiveButton(android.R.string.ok, null).show();
    }

    private void checkForUpdate() {
        final android.app.ProgressDialog wait = android.app.ProgressDialog.show(this, null,
                getString(R.string.ota_checking), true, false);
        new android.os.AsyncTask<Void, Void, Object>() {
            @Override protected Object doInBackground(Void... v) {
                try { return Updater.latest(); } catch (Exception e) { return e; }
            }
            @Override protected void onPostExecute(Object r) {
                wait.dismiss();
                if (isFinishing()) return;
                if (r instanceof Exception) { say(getString(R.string.ota_failed, ((Exception) r).getMessage())); return; }
                final Updater.Release rel = (Updater.Release) r;
                String have = Updater.installed();
                if (Updater.compare(rel.version, have) <= 0) { say(getString(R.string.ota_latest, have)); return; }
                new android.app.AlertDialog.Builder(PowerActivity.this, android.R.style.Theme_Material_Dialog_Alert)
                        .setTitle(getString(R.string.ota_available_title, rel.version))
                        .setMessage(getString(R.string.ota_available, have, (int) (rel.zipSize / (1024 * 1024))))
                        .setNegativeButton(R.string.ota_later, null)
                        .setPositiveButton(R.string.ota_download, new android.content.DialogInterface.OnClickListener() {
                            @Override public void onClick(android.content.DialogInterface d, int w) { download(rel); }
                        }).show();
            }
        }.execute();
    }

    private void download(final Updater.Release rel) {
        String block = Updater.blocker(this, rel);
        if (block != null) { say(block); return; }
        final android.app.ProgressDialog bar = new android.app.ProgressDialog(this);
        bar.setMessage(getString(R.string.ota_downloading));
        bar.setProgressStyle(android.app.ProgressDialog.STYLE_HORIZONTAL);
        bar.setMax(100);
        bar.setCancelable(false);
        bar.show();
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        new android.os.AsyncTask<Void, Integer, Exception>() {
            @Override protected Exception doInBackground(Void... v) {
                try {
                    Updater.download(PowerActivity.this, rel, new Updater.Progress() {
                        int last = -1;
                        @Override public void at(long done, long total) {
                            int pct = total > 0 ? (int) (done * 100 / total) : 0;
                            if (pct != last) { last = pct; publishProgress(pct); }
                        }
                    });
                    return null;
                } catch (Exception e) {
                    return e;
                }
            }
            @Override protected void onProgressUpdate(Integer... p) { bar.setProgress(p[0]); }
            @Override protected void onPostExecute(Exception e) {
                bar.dismiss();
                getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                if (isFinishing()) return;
                if (e != null) { say(getString(R.string.ota_failed, e.getMessage())); return; }
                getSharedPreferences("updater", MODE_PRIVATE).edit().putString("pending", rel.version).apply();
                new android.app.AlertDialog.Builder(PowerActivity.this, android.R.style.Theme_Material_Dialog_Alert)
                        .setTitle(R.string.ota_ready_title).setMessage(R.string.ota_ready)
                        .setNegativeButton(R.string.ota_later, null)
                        .setPositiveButton(R.string.ota_install, new android.content.DialogInterface.OnClickListener() {
                            @Override public void onClick(android.content.DialogInterface d, int w) {
                                String again = Updater.blocker(PowerActivity.this, rel);
                                if (again != null) { say(again); return; }
                                Updater.install();
                            }
                        }).show();
            }
        }.execute();
    }

    /** Updates are flashed from TWRP; this saves people a PC and an adb command. */
    private void askRecovery() {
        new android.app.AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setMessage(R.string.power_recovery_ask)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        ((android.os.PowerManager) getSystemService(POWER_SERVICE)).reboot("recovery");
                    }
                }).show();
    }

    private void row(final String key, int switchId, int timeId, final int defH, final int defM) {
        final SharedPreferences p = PowerSchedule.prefs(this);
        final Switch sw = (Switch) findViewById(switchId);
        final TextView time = (TextView) findViewById(timeId);
        sw.setChecked(p.getBoolean(key + "_on", false));
        showTime(time, p.getInt(key + "_h", defH), p.getInt(key + "_m", defM));
        sw.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton v, boolean on) {
                p.edit().putBoolean(key + "_on", on).apply();
                PowerSchedule.apply(PowerActivity.this);
            }
        });
        time.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                new TimePickerDialog(PowerActivity.this, android.R.style.Theme_Material_Dialog_Alert,
                        new TimePickerDialog.OnTimeSetListener() {
                    @Override public void onTimeSet(TimePicker tp, int h, int m) {
                        p.edit().putInt(key + "_h", h).putInt(key + "_m", m).putBoolean(key + "_on", true).apply();
                        showTime(time, h, m);
                        sw.setChecked(true);
                        PowerSchedule.apply(PowerActivity.this);
                    }
                }, p.getInt(key + "_h", defH), p.getInt(key + "_m", defM),
                        android.text.format.DateFormat.is24HourFormat(PowerActivity.this)).show();
            }
        });
    }

    private void showTime(TextView v, int h, int m) {
        v.setText(String.format("%02d:%02d", h, m));
    }
}
