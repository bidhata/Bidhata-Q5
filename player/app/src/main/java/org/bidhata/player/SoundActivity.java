package org.bidhata.player;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Everything that shapes the sound, one card per effect. Changes are heard at once. */
public class SoundActivity extends Activity {

    private SoundUi.Row eqRow, autoEqRow;
    private SoundUi.Slider xfLen, rgPreamp, rgUntagged, limCeiling, limRelease;
    private SoundUi.Slider compThreshold, compRatio, compAttack, compRelease, compMakeup;
    private SoundUi.Row xfCurve, rgNoClip;
    private boolean bindingEq;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        build();
    }

    private void build() {
        // the title (and its back arrow) stays on screen; the cards scroll under it
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        TextView title = (TextView) LayoutInflater.from(this).inflate(R.layout.page_title, root, false);
        title.setText(R.string.sound_title);
        root.addView(title);
        SoundUi.addBack(this, title);
        ScrollView sv = new ScrollView(this);
        root.addView(sv, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(0, 0, 0, SoundUi.dp(this, 24));
        sv.addView(col);

        // equalizer
        SoundUi.header(col, R.string.sound_sec_eq);
        LinearLayout card = SoundUi.card(col);
        eqRow = new SoundUi.Row(card, getString(R.string.sound_eq), null);
        eqRow.toggle.setVisibility(View.VISIBLE);
        eqRow.toggle.setContentDescription(getString(R.string.sound_eq_switch));
        eqRow.toggle.setOnCheckedChangeListener((btn, on) -> {
            if (bindingEq) return;
            SoundEq eq = SoundEq.get(this);
            eq.enabled = on;
            eq.save(this);
            SoundSettings.pushEq(this, eq);
            bindEq();
        });
        eqRow.view.setOnClickListener(v -> startActivity(new Intent(this, SoundEqActivity.class)));
        autoEqRow = new SoundUi.Row(card, getString(R.string.sound_autoeq), getString(R.string.sound_autoeq_sub));
        autoEqRow.view.setOnClickListener(v -> startActivity(new Intent(this, SoundAutoEqActivity.class)));

        // bass boost: on top of the EQ (or alone), headroom handled in SoundSettings.withBass
        final SoundUi.Slider[] bass = new SoundUi.Slider[1];
        bass[0] = new SoundUi.Slider(card, getString(R.string.sound_bass), SoundUi.Scale.linear(0f, SoundSettings.BASS_MAX, 1f),
                SoundSettings.f(Prefs.get(this), SoundSettings.BASS_DB, 0f),
                v -> v < 0.5f ? getString(R.string.sound_bass_off) : SoundUi.db(v), (v, done) -> {
                    if (done) SoundSettings.commit(this, SoundSettings.BASS_DB, v);
                    else SoundSettings.setLive(SoundSettings.BASS_DB, v);
                    SoundSettings.pushEq(this, SoundEq.get(this));
                });
        SoundUi.add(card, bass[0].view);
        SoundUi.choice(card, R.string.sound_bass_freq, R.array.sound_bass_freqs, 0, SoundSettings.BASS_FREQ,
                w -> SoundSettings.pushEq(this, SoundEq.get(this)));

        // crossfeed
        SoundUi.header(col, R.string.sound_sec_space);
        card = SoundUi.card(col);
        SoundUi.Row cf = SoundUi.choice(card, R.string.sound_crossfeed, R.array.sound_crossfeed_levels,
                R.array.sound_crossfeed_help, SoundSettings.CROSSFEED, w -> SoundSettings.push(this, SoundSettings.CROSSFEED_S));
        cf.setSub(getString(R.string.sound_crossfeed_sub));

        // crossfade
        SoundUi.header(col, R.string.sound_sec_crossfade);
        card = SoundUi.card(col);
        SoundUi.toggle(card, R.string.sound_crossfade, R.string.sound_crossfade_sub, SoundSettings.XF_ON, false, on -> {
            SoundSettings.push(this, SoundSettings.CROSSFADE);
            refresh();
        });
        xfLen = SoundUi.pref(card, R.string.sound_crossfade_len, SoundUi.Scale.linear(0.5f, 12f, 0.5f),
                SoundSettings.XF_SECS, SoundSettings.DEF_XF_SECS, v -> SoundUi.num(v, "%.1f s"), SoundSettings.CROSSFADE);
        xfCurve = SoundUi.choice(card, R.string.sound_crossfade_curve, R.array.sound_crossfade_curves, 0,
                SoundSettings.XF_CURVE, w -> SoundSettings.push(this, SoundSettings.CROSSFADE));

        // ReplayGain
        SoundUi.header(col, R.string.sound_sec_rg);
        card = SoundUi.card(col);
        SoundUi.choice(card, R.string.sound_rg_mode, R.array.sound_rg_modes, R.array.sound_rg_modes_help,
                SoundSettings.RG_MODE, w -> {
                    SoundSettings.push(this, SoundSettings.REPLAYGAIN);
                    refresh();
                });
        rgPreamp = SoundUi.pref(card, R.string.sound_rg_preamp, SoundUi.Scale.linear(-15f, 15f, 0.5f),
                SoundSettings.RG_PREAMP, 0f, SoundUi::db, SoundSettings.REPLAYGAIN);
        rgNoClip = SoundUi.toggle(card, R.string.sound_rg_noclip, R.string.sound_rg_noclip_sub, SoundSettings.RG_NOCLIP, true,
                on -> SoundSettings.push(this, SoundSettings.REPLAYGAIN));
        rgUntagged = SoundUi.pref(card, R.string.sound_rg_untagged, SoundUi.Scale.linear(-15f, 15f, 0.5f),
                SoundSettings.RG_UNTAGGED, 0f, SoundUi::db, SoundSettings.REPLAYGAIN);

        // limiter and compressor
        SoundUi.header(col, R.string.sound_sec_dynamics);
        card = SoundUi.card(col);
        SoundUi.toggle(card, R.string.sound_limiter, R.string.sound_limiter_sub, SoundSettings.LIM_ON, false, on -> {
            SoundSettings.push(this, SoundSettings.DYNAMICS);
            refresh();
        });
        limCeiling = SoundUi.pref(card, R.string.sound_ceiling, SoundUi.Scale.linear(-12f, 0f, 0.1f),
                SoundSettings.LIM_CEILING, SoundSettings.DEF_LIM_CEILING, SoundUi::db, SoundSettings.DYNAMICS);
        limRelease = SoundUi.pref(card, R.string.sound_release, SoundUi.Scale.linear(20f, 300f, 5f),
                SoundSettings.LIM_RELEASE, SoundSettings.DEF_LIM_RELEASE, v -> SoundUi.num(v, "%.0f ms"), SoundSettings.DYNAMICS);
        card = SoundUi.card(col);
        ((LinearLayout.LayoutParams) card.getLayoutParams()).topMargin = SoundUi.dp(this, 12);
        SoundUi.toggle(card, R.string.sound_compressor, R.string.sound_compressor_sub, SoundSettings.COMP_ON, false, on -> {
            SoundSettings.push(this, SoundSettings.DYNAMICS);
            refresh();
        });
        compThreshold = SoundUi.pref(card, R.string.sound_threshold, SoundUi.Scale.linear(-36f, 0f, 0.5f),
                SoundSettings.COMP_THRESHOLD, SoundSettings.DEF_COMP_THRESHOLD, SoundUi::db, SoundSettings.DYNAMICS);
        compRatio = SoundUi.pref(card, R.string.sound_ratio, SoundUi.Scale.linear(1f, 12f, 0.5f),
                SoundSettings.COMP_RATIO, SoundSettings.DEF_COMP_RATIO, v -> SoundUi.num(v, "%.1f : 1"), SoundSettings.DYNAMICS);
        compAttack = SoundUi.pref(card, R.string.sound_attack, SoundUi.Scale.linear(1f, 100f, 1f),
                SoundSettings.COMP_ATTACK, SoundSettings.DEF_COMP_ATTACK, v -> SoundUi.num(v, "%.0f ms"), SoundSettings.DYNAMICS);
        compRelease = SoundUi.pref(card, R.string.sound_release, SoundUi.Scale.linear(20f, 500f, 10f),
                SoundSettings.COMP_RELEASE, SoundSettings.DEF_COMP_RELEASE, v -> SoundUi.num(v, "%.0f ms"), SoundSettings.DYNAMICS);
        compMakeup = SoundUi.pref(card, R.string.sound_makeup, SoundUi.Scale.linear(0f, 12f, 0.5f),
                SoundSettings.COMP_MAKEUP, SoundSettings.DEF_COMP_MAKEUP, SoundUi::db, SoundSettings.DYNAMICS);

        // speed and tuning
        SoundUi.header(col, R.string.sound_sec_speed);
        card = SoundUi.card(col);
        SoundUi.pref(card, R.string.sound_speed, SoundUi.Scale.linear(0.5f, 2f, 0.05f),
                SoundSettings.SPEED, 1f, v -> SoundUi.num(v, "%.2f×"), SoundSettings.SPEED_S).withSub(R.string.sound_speed_sub);
        SoundUi.toggle(card, R.string.sound_432, R.string.sound_432_sub, SoundSettings.TUNE_432, false,
                on -> SoundSettings.push(this, SoundSettings.SPEED_S));
        SoundUi.pref(card, R.string.sound_pitch, SoundUi.Scale.linear(-12f, 12f, 1f),
                SoundSettings.PITCH, 0f, v -> v == 0 ? "0 st" : SoundUi.num(v, "%+.0f st"), SoundSettings.SPEED_S)
                .withSub(R.string.sound_pitch_sub);

        // reset
        TextView hint = (TextView) LayoutInflater.from(this).inflate(R.layout.sound_header, col, false);
        hint.setText(R.string.sound_hold_reset);
        col.addView(hint);
        card = SoundUi.card(col);
        SoundUi.Row reset = new SoundUi.Row(card, getString(R.string.sound_reset_all), null);
        reset.title.setTextColor(getColor(R.color.accent));
        reset.view.setOnClickListener(v -> SoundUi.show(new AlertDialog.Builder(this, R.style.Theme_Player_Dialog)
                .setMessage(R.string.sound_reset_all_q)
                .setPositiveButton(R.string.sound_reset, (d, w) -> {
                    SoundSettings.resetAll(this);
                    build();
                })
                .setNegativeButton(R.string.sound_cancel, null)));

        setContentView(root);
        refresh();
        bindEq();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // the equalizer and AutoEQ screens change what these rows say
        bindEq();
    }

    private void bindEq() {
        if (eqRow == null) return;
        SoundEq eq = SoundEq.get(this);
        bindingEq = true;
        eqRow.toggle.setChecked(eq.enabled);
        bindingEq = false;
        eqRow.setSub(eq.enabled ? getString(R.string.sound_eq_summary,
                getString(eq.parametric ? R.string.sound_parametric : R.string.sound_graphic), SoundEqActivity.presetLabel(this, eq))
                : getString(R.string.sound_eq_off));
        boolean autoEq = eq.parametric && !eq.autoEqId.isEmpty();
        autoEqRow.setSub(autoEq ? getString(R.string.sound_autoeq_active, eq.paramName) : getString(R.string.sound_autoeq_sub));
    }

    /** Settings that depend on a switch are greyed out while it is off. */
    private void refresh() {
        SharedPreferences p = Prefs.get(this);
        boolean xf = p.getBoolean(SoundSettings.XF_ON, false);
        xfLen.setEnabled(xf);
        xfCurve.setEnabled(xf);
        boolean rg = p.getInt(SoundSettings.RG_MODE, 0) != 0;
        rgPreamp.setEnabled(rg);
        rgNoClip.setEnabled(rg);
        rgUntagged.setEnabled(rg);
        boolean lim = p.getBoolean(SoundSettings.LIM_ON, false);
        limCeiling.setEnabled(lim);
        limRelease.setEnabled(lim);
        boolean comp = p.getBoolean(SoundSettings.COMP_ON, false);
        for (SoundUi.Slider s : new SoundUi.Slider[] { compThreshold, compRatio, compAttack, compRelease, compMakeup }) s.setEnabled(comp);
    }
}
