package org.bidhata.player;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Outline;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

/** Building blocks of the Sound screens: grouped cards, switch/choice rows and sliders. */
final class SoundUi {
    private SoundUi() { }

    static int dp(Context c, float v) { return Math.round(v * c.getResources().getDisplayMetrics().density); }

    /**
     * Puts a 48dp back arrow before a page title: the Q5 may have no usable hardware Back key.
     */
    static void addBack(final android.app.Activity a, TextView title) {
        ViewGroup parent = (ViewGroup) title.getParent();
        int index = parent.indexOfChild(title);
        android.widget.ImageButton back = new android.widget.ImageButton(a);
        back.setImageResource(R.drawable.ic_back);
        back.setBackgroundResource(R.drawable.round_btn);
        back.setContentDescription(a.getString(R.string.sound_back));
        back.setOnClickListener(v -> a.finish());
        int size = dp(a, 48);
        title.setPadding(dp(a, 2), title.getPaddingTop(), title.getPaddingRight(), title.getPaddingBottom());
        if (parent instanceof LinearLayout && ((LinearLayout) parent).getOrientation() == LinearLayout.HORIZONTAL) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(size, size);
            lp.leftMargin = dp(a, 4);
            lp.bottomMargin = dp(a, 2);
            parent.addView(back, index, lp);
            return;
        }
        ViewGroup.LayoutParams old = title.getLayoutParams();
        parent.removeView(title);
        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.BOTTOM);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(size, size);
        lp.leftMargin = dp(a, 4);
        lp.bottomMargin = dp(a, 2);
        row.addView(back, lp);
        row.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        parent.addView(row, index, old);
    }

    /** Every dialog closes on a tap outside it as well as on its Cancel button. */
    static AlertDialog show(AlertDialog.Builder b) {
        AlertDialog d = b.create();
        d.setCanceledOnTouchOutside(true);
        d.show();
        return d;
    }

    static void header(ViewGroup parent, int text) {
        TextView t = (TextView) LayoutInflater.from(parent.getContext()).inflate(R.layout.sound_header, parent, false);
        t.setText(text);
        parent.addView(t);
    }

    /** A rounded group; its rows are clipped to the corners so ripples stay inside. */
    static LinearLayout card(ViewGroup parent) {
        Context c = parent.getContext();
        LinearLayout card = new LinearLayout(c);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.sound_card);
        round(card);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = lp.rightMargin = dp(c, 12);
        parent.addView(card, lp);
        return card;
    }

    static void round(View v) {
        final float r = dp(v.getContext(), 18);
        v.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View view, Outline o) { o.setRoundRect(0, 0, view.getWidth(), view.getHeight(), r); }
        });
        v.setClipToOutline(true);
    }

    /** Adds a row to a card, with a hairline above it unless it is the first. */
    static void add(LinearLayout card, View row) {
        if (card.getChildCount() > 0) {
            View line = new View(card.getContext());
            line.setBackgroundResource(R.drawable.sound_divider);
            card.addView(line, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1));
        }
        card.addView(row);
    }

    // ---- rows ----

    static final class Row {
        final View view;
        final TextView title, sub, value;
        final Switch toggle;

        Row(LinearLayout card, CharSequence titleText, CharSequence subText) {
            view = LayoutInflater.from(card.getContext()).inflate(R.layout.sound_row, card, false);
            title = (TextView) view.findViewById(R.id.title);
            sub = (TextView) view.findViewById(R.id.sub);
            value = (TextView) view.findViewById(R.id.value);
            toggle = (Switch) view.findViewById(R.id.toggle);
            title.setText(titleText);
            setSub(subText);
            add(card, view);
        }

        void setSub(CharSequence s) {
            sub.setText(s);
            sub.setVisibility(s == null || s.length() == 0 ? View.GONE : View.VISIBLE);
        }

        void setValue(CharSequence s) {
            value.setText(s);
            value.setVisibility(View.VISIBLE);
        }

        void setEnabled(boolean on) { SoundUi.setEnabled(view, on); }
    }

    static void setEnabled(View v, boolean on) {
        v.setAlpha(on ? 1f : 0.38f);
        setEnabledDeep(v, on);
    }

    private static void setEnabledDeep(View v, boolean on) {
        v.setEnabled(on);
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) setEnabledDeep(g.getChildAt(i), on);
        }
    }

    interface OnBool { void changed(boolean on); }
    interface OnInt { void changed(int which); }

    /** A switch row saved under key; the whole row is the touch target. */
    static Row toggle(LinearLayout card, int title, int sub, final String key, boolean def, final OnBool after) {
        final Context c = card.getContext();
        final Row r = new Row(card, c.getString(title), sub != 0 ? c.getString(sub) : null);
        r.toggle.setVisibility(View.VISIBLE);
        r.toggle.setChecked(Prefs.get(c).getBoolean(key, def));
        r.toggle.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton b, boolean on) {
                Prefs.get(c).edit().putBoolean(key, on).apply();
                if (after != null) after.changed(on);
            }
        });
        r.view.setOnClickListener(v -> r.toggle.toggle());
        return r;
    }

    /** A row that opens a single-choice dialog; the choice index is saved under key. */
    static Row choice(LinearLayout card, final int title, final int labels, final int help, final String key, final OnInt after) {
        final Context c = card.getContext();
        final String[] names = c.getResources().getStringArray(labels);
        final Row r = new Row(card, c.getString(title), null);
        int cur = Math.max(0, Math.min(names.length - 1, Prefs.get(c).getInt(key, 0)));
        r.setValue(names[cur]);
        r.view.setOnClickListener(v -> {
            int now = Math.max(0, Math.min(names.length - 1, Prefs.get(c).getInt(key, 0)));
            String[] items = help != 0 ? c.getResources().getStringArray(help) : names;
            show(new AlertDialog.Builder(c, R.style.Theme_Player_Dialog)
                    .setTitle(title)
                    .setSingleChoiceItems(items, now, (d, which) -> {
                        Prefs.get(c).edit().putInt(key, which).apply();
                        r.setValue(names[which]);
                        if (after != null) after.changed(which);
                        d.dismiss();
                    })
                    .setNegativeButton(R.string.sound_cancel, null));
        });
        return r;
    }

    // ---- sliders ----

    interface Format { String text(float v); }

    /** Maps a value to SeekBar steps (linear, or logarithmic for frequency and Q). */
    static final class Scale {
        final float min, max, step;
        final boolean log;
        final int steps;

        private Scale(float min, float max, float step, boolean log, int steps) {
            this.min = min; this.max = max; this.step = step; this.log = log; this.steps = steps;
        }

        static Scale linear(float min, float max, float step) {
            return new Scale(min, max, step, false, Math.round((max - min) / step));
        }

        static Scale log(float min, float max, int steps) { return new Scale(min, max, 0, true, steps); }

        float value(int p) {
            if (log) return (float) (min * Math.pow(max / min, p / (double) steps));
            // round to the step so 0.05 steps don't print as 1.0499999
            float v = min + p * step;
            return Math.round(v / step) * step;
        }

        int progress(float v) {
            v = Math.max(min, Math.min(max, v));
            if (log) return (int) Math.round(Math.log(v / min) / Math.log(max / min) * steps);
            return Math.round((v - min) / step);
        }
    }

    interface OnSlide {
        /** done: the finger left the slider (or a button/reset set it) */
        void changed(float v, boolean done);
    }

    static final class Slider {
        final View view;
        final TextView title, value, sub;
        final SeekBar seek;
        final Scale scale;
        final Format format;
        float current;
        private boolean tracking;

        Slider(ViewGroup parent, CharSequence titleText, Scale scale, float initial, Format format, final OnSlide listener) {
            this.scale = scale;
            this.format = format;
            view = LayoutInflater.from(parent.getContext()).inflate(R.layout.sound_slider, parent, false);
            title = (TextView) view.findViewById(R.id.title);
            value = (TextView) view.findViewById(R.id.value);
            sub = (TextView) view.findViewById(R.id.sub);
            seek = (SeekBar) view.findViewById(R.id.seek);
            title.setText(titleText);
            seek.setMax(scale.steps);
            set(initial);
            seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                    if (!fromUser) return;
                    current = Slider.this.scale.value(p);
                    showValue();
                    listener.changed(current, !tracking);
                }
                @Override public void onStartTrackingTouch(SeekBar s) { tracking = true; }
                @Override public void onStopTrackingTouch(SeekBar s) {
                    tracking = false;
                    listener.changed(current, true);
                }
            });
            View.OnClickListener nudge = v -> {
                int p = Math.max(0, Math.min(Slider.this.scale.steps, seek.getProgress() + (v.getId() == R.id.plus ? 1 : -1)));
                seek.setProgress(p);
                current = Slider.this.scale.value(p);
                showValue();
                listener.changed(current, true);
            };
            view.findViewById(R.id.minus).setOnClickListener(nudge);
            view.findViewById(R.id.plus).setOnClickListener(nudge);
        }

        /** Shows the fine −/+ buttons beside the slider. */
        Slider withButtons() {
            view.findViewById(R.id.minus).setVisibility(View.VISIBLE);
            view.findViewById(R.id.plus).setVisibility(View.VISIBLE);
            seek.setPadding(dp(view.getContext(), 8), seek.getPaddingTop(), dp(view.getContext(), 8), seek.getPaddingBottom());
            return this;
        }

        Slider withSub(int text) {
            sub.setText(text);
            sub.setVisibility(View.VISIBLE);
            return this;
        }

        void set(float v) {
            current = v;
            seek.setProgress(scale.progress(v));
            showValue();
        }

        private void showValue() {
            String s = format.text(current);
            value.setText(s);
            seek.setContentDescription(title.getText() + " " + s);
        }

        void setEnabled(boolean on) { SoundUi.setEnabled(view, on); }
    }

    /**
     * A slider bound to a saved float: the engine hears it while dragging, the file is written on
     * release, and holding the title puts it back to its default.
     */
    static Slider pref(LinearLayout card, int title, Scale scale, final String key, final float def,
                       Format format, final int section) {
        final Context c = card.getContext();
        final Slider[] self = new Slider[1];
        Slider s = new Slider(card, c.getString(title), scale, SoundSettings.f(Prefs.get(c), key, def), format, (v, done) -> {
            if (done) SoundSettings.commit(c, key, v); else SoundSettings.setLive(key, v);
            SoundSettings.push(c, section);
        });
        self[0] = s;
        s.view.findViewById(R.id.head).setOnLongClickListener(v -> {
            if (!self[0].seek.isEnabled()) return false;
            self[0].set(def);
            SoundSettings.commit(c, key, def);
            SoundSettings.push(c, section);
            return true;
        });
        add(card, s.view);
        return s;
    }

    // ---- number formats ----

    static String db(float v) {
        if (Math.abs(v) < 0.05f) return "0 dB";
        return String.format(java.util.Locale.getDefault(), "%+.1f dB", v);
    }

    static String hz(float f) {
        if (f >= 10000) return String.format(java.util.Locale.getDefault(), "%.1f kHz", f / 1000f);
        if (f >= 1000) return String.format(java.util.Locale.getDefault(), "%.2f kHz", f / 1000f);
        return String.format(java.util.Locale.getDefault(), "%.0f Hz", f);
    }

    static String num(float v, String pattern) { return String.format(java.util.Locale.getDefault(), pattern, v); }
}
