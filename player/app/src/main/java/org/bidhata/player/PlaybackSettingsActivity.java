package org.bidhata.player;

import android.app.Activity;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

/** Playback settings: repeat, shuffle, what a tap plays, and the headphone / Bluetooth / USB rules. */
public class PlaybackSettingsActivity extends Activity {

    private static final int[] WINDOWS = {1, 2, 5, 10, 30};

    private LinearLayout col;
    private SharedPreferences prefs;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = Prefs.get(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        LayoutInflater.from(this).inflate(R.layout.queue_header, root, true);
        ScrollView sv = new ScrollView(this);
        col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(0, 0, 0, Math.round(16 * getResources().getDisplayMetrics().density));
        sv.addView(col);
        root.addView(sv, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        setContentView(root);
        QueueUi.header(this, getString(R.string.queue_playback));
        build();
    }

    private void build() {
        col.removeAllViews();
        section(R.string.queue_set_order);
        final int repeat = prefs.getInt(PlaybackService.K_REPEAT, PlaybackService.REPEAT_OFF);
        final int[] repeatNames = {R.string.repeat_off, R.string.repeat_all, R.string.repeat_one};
        choice(R.string.queue_set_repeat, repeatNames, repeat, which -> {
            PlaybackService s = PlaybackService.get();
            if (s != null) s.setRepeatMode(which);
            else prefs.edit().putInt(PlaybackService.K_REPEAT, which).apply();
        });
        final int[] shuffleNames = {R.string.queue_shuffle_off, R.string.queue_shuffle_songs, R.string.queue_shuffle_albums};
        choice(R.string.queue_set_shuffle, shuffleNames, prefs.getInt(PlaybackService.K_SHUFFLE, 0), which -> {
            PlaybackService s = PlaybackService.get();
            if (s != null) s.setShuffleMode(which);
            else prefs.edit().putInt(PlaybackService.K_SHUFFLE, which).apply();
        });
        choice(R.string.queue_set_tap, new int[] {R.string.queue_tap_list, R.string.queue_tap_song},
                prefs.getBoolean(PlaybackService.K_TAP_SINGLE, false) ? 1 : 0,
                which -> prefs.edit().putBoolean(PlaybackService.K_TAP_SINGLE, which == 1).apply());
        info(R.string.queue_set_gapless, getString(R.string.queue_set_gapless_sub));

        section(R.string.queue_set_outputs);
        toggle(R.string.queue_set_bt_pause, getString(R.string.queue_set_bt_pause_sub), AudioRoutes.K_BT_PAUSE, true);
        int min = prefs.getInt(AudioRoutes.K_BT_RESUME_MIN, 5);
        toggle(R.string.queue_set_bt_resume, getString(R.string.queue_set_bt_resume_sub, minutes(min)),
                AudioRoutes.K_BT_RESUME, false);
        if (prefs.getBoolean(AudioRoutes.K_BT_RESUME, false)) {
            int at = 2;
            String[] names = new String[WINDOWS.length];
            for (int i = 0; i < WINDOWS.length; i++) {
                names[i] = minutes(WINDOWS[i]);
                if (WINDOWS[i] == min) at = i;
            }
            choice(R.string.queue_set_bt_window, names, at,
                    which -> prefs.edit().putInt(AudioRoutes.K_BT_RESUME_MIN, WINDOWS[which]).apply());
        }
        toggle(R.string.queue_set_wired_resume, getString(R.string.queue_set_wired_resume_sub), AudioRoutes.K_WIRED_RESUME, false);
        toggle(R.string.queue_set_usb_pause, null, AudioRoutes.K_USB_PAUSE, true);
        info(R.string.queue_set_buttons, getString(R.string.queue_set_buttons_sub));
    }

    private String minutes(int m) { return m == 1 ? getString(R.string.queue_one_minute) : getString(R.string.queue_minutes, m); }

    private void section(int title) {
        TextView t = (TextView) LayoutInflater.from(this).inflate(R.layout.queue_section, col, false);
        t.setText(title);
        col.addView(t);
    }

    private View row(int title, String sub) {
        View v = LayoutInflater.from(this).inflate(R.layout.queue_setting_row, col, false);
        ((TextView) v.findViewById(R.id.title)).setText(title);
        TextView s = (TextView) v.findViewById(R.id.sub);
        s.setText(sub);
        s.setVisibility(sub == null ? View.GONE : View.VISIBLE);
        col.addView(v);
        return v;
    }

    private void info(int title, String sub) {
        View v = row(title, sub);
        v.findViewById(R.id.toggle).setVisibility(View.GONE);
        v.setBackground(null);
    }

    private void toggle(int title, String sub, final String key, boolean def) {
        View v = row(title, sub);
        final Switch sw = (Switch) v.findViewById(R.id.toggle);
        sw.setChecked(prefs.getBoolean(key, def));
        v.setOnClickListener(x -> {
            prefs.edit().putBoolean(key, !sw.isChecked()).apply();
            // the reconnect window row comes and goes with its switch
            build();
        });
    }

    interface Pick { void picked(int which); }

    private void choice(int title, int[] names, int current, Pick pick) {
        String[] s = new String[names.length];
        for (int i = 0; i < names.length; i++) s[i] = getString(names[i]);
        choice(title, s, current, pick);
    }

    private void choice(final int title, final String[] names, final int current, final Pick pick) {
        View v = row(title, names[Math.max(0, Math.min(current, names.length - 1))]);
        v.findViewById(R.id.toggle).setVisibility(View.GONE);
        v.setOnClickListener(x -> QueueMenu.show(QueueMenu.dialog(this).setTitle(title)
                .setSingleChoiceItems(names, current, (d, which) -> {
                    d.dismiss();
                    pick.picked(which);
                    build();
                })
                .setNegativeButton(R.string.queue_cancel, null)));
    }
}
