package org.bidhata.launcher;

import android.app.Activity;
import android.content.ContentResolver;
import android.content.Context;
import android.content.res.Configuration;
import android.os.Bundle;
import android.provider.Settings;
import android.util.Log;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

/** Display: brightness, screen timeout and text size. */
public class DisplayActivity extends Activity {

    private static final String TAG = "BidhataDisplay";

    // the timeouts that make sense on a player: short, because the screen is the biggest drain
    private static final int[] TIMEOUTS = {15000, 30000, 60000, 120000, 300000, 600000};
    private static final float[] SCALES = {0.9f, 1.0f, 1.1f, 1.25f};
    private static final int[] SCALE_NAMES = {R.string.text_small, R.string.text_normal, R.string.text_large, R.string.text_huge};

    private View timeoutRow, textRow;

    static String summary(Context c) {
        int b = Settings.System.getInt(c.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, 128);
        return c.getString(R.string.display_sub, Math.round(b * 100f / 255), timeoutName(c, timeout(c)));
    }

    private static int timeout(Context c) {
        return Settings.System.getInt(c.getContentResolver(), Settings.System.SCREEN_OFF_TIMEOUT, 30000);
    }

    private static String timeoutName(Context c, int ms) {
        return ms < 60000 ? c.getString(R.string.seconds, ms / 1000) : c.getString(R.string.minutes, ms / 60000);
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        final ContentResolver cr = getContentResolver();
        LinearLayout col = Rows.page(this);
        col.addView(Rows.title(this, getString(R.string.hub_display)));

        col.addView(Rows.heading(this, getString(R.string.brightness)));
        SeekBar bright = new SeekBar(this);
        bright.setMax(255 - 10);
        bright.setProgress(Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS, 128) - 10);
        bright.setPadding(Rows.dp(this, 16), Rows.dp(this, 14), Rows.dp(this, 16), Rows.dp(this, 14));
        bright.setBackgroundResource(R.drawable.tile_bg);
        bright.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean user) {
                if (!user) return;
                // preview on this window at once, store the system value as the finger moves
                WindowManager.LayoutParams lp = getWindow().getAttributes();
                lp.screenBrightness = (p + 10) / 255f;
                getWindow().setAttributes(lp);
                Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
                Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS, p + 10);
            }
            @Override public void onStartTrackingTouch(SeekBar s) { }
            @Override public void onStopTrackingTouch(SeekBar s) { }
        });
        col.addView(bright);

        col.addView(Rows.heading(this, getString(R.string.screen)));
        timeoutRow = Rows.row(this, getString(R.string.screen_off_after), null, new View.OnClickListener() {
            @Override public void onClick(View v) { pickTimeout(); }
        });
        col.addView(timeoutRow);
        textRow = Rows.row(this, getString(R.string.text_size), null, new View.OnClickListener() {
            @Override public void onClick(View v) { pickScale(); }
        });
        col.addView(textRow);
        TouchOffset.addRow(this, col);
        bootRow = Rows.row(this, getString(R.string.bootname_title), BootName.current(this), new View.OnClickListener() {
            @Override public void onClick(View v) { askBootName(); }
        });
        col.addView(bootRow);
        TextView note = new TextView(this);
        note.setText(R.string.display_note);
        note.setTextColor(getColor(R.color.text_dim));
        note.setTextSize(12);
        note.setPadding(Rows.dp(this, 4), Rows.dp(this, 10), 0, 0);
        col.addView(note);
        refresh();
    }

    private void refresh() {
        Rows.setSub(timeoutRow, timeoutName(this, timeout(this)));
        float now = getResources().getConfiguration().fontScale;
        int best = 1;
        for (int i = 0; i < SCALES.length; i++) if (Math.abs(SCALES[i] - now) < Math.abs(SCALES[best] - now)) best = i;
        Rows.setSub(textRow, getString(SCALE_NAMES[best]));
    }

    private View bootRow;

    /** Ask for a name; the personal boot animation is built in the background. */
    private void askBootName() {
        final android.widget.EditText in = new android.widget.EditText(this);
        in.setSingleLine(true);
        in.setHint(R.string.bootname_hint);
        in.setFilters(new android.text.InputFilter[] { new android.text.InputFilter.LengthFilter(16),
                new android.text.InputFilter.AllCaps() });
        in.setText(BootName.current(this));
        new android.app.AlertDialog.Builder(this, R.style.Theme_Bidhata_Dialog)
                .setTitle(R.string.bootname_title)
                .setView(in)
                .setPositiveButton(R.string.bootname_save, new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        final String name = in.getText().toString().trim();
                        if (name.isEmpty() || name.equals(BootName.DEFAULT)) {
                            BootName.reset(DisplayActivity.this);
                            Rows.setSub(bootRow, BootName.DEFAULT);
                            return;
                        }
                        Rows.setSub(bootRow, getString(R.string.bootname_working));
                        BootName.save(DisplayActivity.this, name, new BootName.Done() {
                            @Override public void done(boolean ok) {
                                if (isDestroyed()) return;
                                Rows.setSub(bootRow, ok ? name : getString(R.string.bootname_failed));
                                if (ok) android.widget.Toast.makeText(DisplayActivity.this, R.string.bootname_done,
                                        android.widget.Toast.LENGTH_SHORT).show();
                            }
                        });
                    }
                })
                .setNeutralButton(R.string.bootname_default, new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        BootName.reset(DisplayActivity.this);
                        Rows.setSub(bootRow, BootName.DEFAULT);
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show().setCanceledOnTouchOutside(true);
    }

    private void pickTimeout() {
        String[] names = new String[TIMEOUTS.length];
        int cur = -1; // a value set elsewhere that isn't in the list: nothing ticked
        for (int i = 0; i < TIMEOUTS.length; i++) {
            names[i] = timeoutName(this, TIMEOUTS[i]);
            if (TIMEOUTS[i] == timeout(this)) cur = i;
        }
        new android.app.AlertDialog.Builder(this, R.style.Theme_Bidhata_Dialog)
                .setTitle(R.string.screen_off_after)
                .setSingleChoiceItems(names, cur, new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        Settings.System.putInt(getContentResolver(), Settings.System.SCREEN_OFF_TIMEOUT, TIMEOUTS[w]);
                        d.dismiss();
                        refresh();
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show().setCanceledOnTouchOutside(true);
    }

    private void pickScale() {
        String[] names = new String[SCALES.length];
        for (int i = 0; i < SCALES.length; i++) names[i] = getString(SCALE_NAMES[i]);
        new android.app.AlertDialog.Builder(this, R.style.Theme_Bidhata_Dialog)
                .setTitle(R.string.text_size)
                .setItems(names, new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) { setFontScale(SCALES[w]); }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show().setCanceledOnTouchOutside(true);
    }

    /**
     * Text size is a system configuration change. There is no public call for it on Android 6, so
     * this does what Settings does (ActivityManagerNative.updatePersistentConfiguration); the
     * launcher holds CHANGE_CONFIGURATION as a platform app.
     */
    private void setFontScale(float scale) {
        try {
            Class<?> amn = Class.forName("android.app.ActivityManagerNative");
            Object am = amn.getMethod("getDefault").invoke(null);
            Configuration c = (Configuration) am.getClass().getMethod("getConfiguration").invoke(am);
            c.fontScale = scale;
            am.getClass().getMethod("updatePersistentConfiguration", Configuration.class).invoke(am, c);
        } catch (Exception e) {
            Log.w(TAG, "font scale failed", e);
        }
    }
}
