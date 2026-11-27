package org.bidhata.player;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.SharedPreferences;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

/** The small settings sheet behind Now playing's ⋮ button. All keys start with "np.". */
final class NpSettings {
    private NpSettings() { }

    static final String COLOURS = "np.album_colours", AWAKE = "np.keep_screen_on";

    static boolean colours(SharedPreferences p) { return p.getBoolean(COLOURS, true); }

    /** changed runs after every change, so the screen follows at once. */
    static void show(final Activity a, final Runnable changed) {
        final SharedPreferences p = Prefs.get(a);
        float dp = a.getResources().getDisplayMetrics().density;
        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding((int) (20 * dp), (int) (8 * dp), (int) (20 * dp), (int) (8 * dp));

        toggle(a, col, p, LyricsLoader.PREF_DOWNLOAD, false, R.string.np_set_lyrics, R.string.np_set_lyrics_sub, changed);
        toggle(a, col, p, Waveform.PREF, false, R.string.np_set_waveform, R.string.np_set_waveform_sub, changed);
        toggle(a, col, p, COLOURS, true, R.string.np_set_colours, R.string.np_set_colours_sub, changed);
        toggle(a, col, p, AWAKE, false, R.string.np_set_awake, R.string.np_set_awake_sub, changed);

        TextView head = new TextView(a);
        head.setText(R.string.np_set_visualizer);
        head.setTextColor(a.getColor(R.color.text));
        head.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        head.setPadding(0, (int) (14 * dp), 0, (int) (4 * dp));
        col.addView(head);
        RadioGroup styles = new RadioGroup(a);
        styles.setOrientation(RadioGroup.HORIZONTAL);
        int[] names = { R.string.np_style_bars, R.string.np_style_mirror, R.string.np_style_wave };
        int current = p.getInt(VisualizerView.PREF_STYLE, VisualizerView.BARS);
        for (int i = 0; i < names.length; i++) {
            RadioButton r = new RadioButton(a);
            r.setId(View.generateViewId());
            r.setTag(i);
            r.setText(names[i]);
            r.setTextColor(a.getColor(R.color.text));
            r.setMinHeight((int) (48 * dp));
            r.setPadding(r.getPaddingLeft(), 0, (int) (12 * dp), 0);
            styles.addView(r);
            if (i == current) r.setChecked(true);
        }
        styles.setOnCheckedChangeListener(new RadioGroup.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(RadioGroup g, int id) {
                View r = g.findViewById(id);
                if (r == null) return;
                p.edit().putInt(VisualizerView.PREF_STYLE, (Integer) r.getTag()).apply();
                changed.run();
            }
        });
        col.addView(styles);

        ScrollView sv = new ScrollView(a);
        sv.addView(col);
        AlertDialog d = new AlertDialog.Builder(a, R.style.Theme_Player_Dialog)
                .setTitle(R.string.np_options)
                .setView(sv)
                .setPositiveButton(R.string.np_done, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) { d.dismiss(); }
                })
                .create();
        // there may be no Back key: a Done button, and a margin to tap outside
        d.setCanceledOnTouchOutside(true);
        d.show();
        int screen = a.getResources().getDisplayMetrics().heightPixels;
        android.view.View root = d.getWindow().getDecorView();
        root.measure(android.view.View.MeasureSpec.makeMeasureSpec(a.getResources().getDisplayMetrics().widthPixels,
                android.view.View.MeasureSpec.AT_MOST), android.view.View.MeasureSpec.UNSPECIFIED);
        if (root.getMeasuredHeight() > screen * 0.75f)
            d.getWindow().setLayout(android.view.ViewGroup.LayoutParams.WRAP_CONTENT, (int) (screen * 0.75f));
    }

    private static void toggle(Activity a, LinearLayout col, final SharedPreferences p, final String key,
                               boolean def, int title, int sub, final Runnable changed) {
        float dp = a.getResources().getDisplayMetrics().density;
        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight((int) (52 * dp));
        LinearLayout words = new LinearLayout(a);
        words.setOrientation(LinearLayout.VERTICAL);
        TextView t = new TextView(a);
        t.setText(title);
        t.setTextColor(a.getColor(R.color.text));
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        TextView s = new TextView(a);
        s.setText(sub);
        s.setTextColor(a.getColor(R.color.text_dim));
        s.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        words.addView(t);
        words.addView(s);
        row.addView(words, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        final Switch sw = new Switch(a);
        sw.setChecked(p.getBoolean(key, def));
        sw.setContentDescription(a.getString(title));
        sw.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton b, boolean on) {
                p.edit().putBoolean(key, on).apply();
                changed.run();
            }
        });
        row.addView(sw);
        // the whole row is the target, not just the little switch
        row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { sw.toggle(); }
        });
        row.setBackgroundResource(R.drawable.row_bg);
        col.addView(row);
    }
}
