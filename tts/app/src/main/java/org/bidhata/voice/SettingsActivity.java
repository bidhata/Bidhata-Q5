package org.bidhata.voice;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.os.Bundle;
import android.speech.tts.TextToSpeech;
import android.text.InputType;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import org.bidhata.voice.text.Script;

import java.util.List;

/** Settings, also the launcher entry and Android's "engine settings" page. */
public class SettingsActivity extends Activity {
    private static final String[] LANGS = {Script.BEN, Script.HIN, Script.ENG};
    private static final int[] LANG_NAMES = {R.string.lang_ben, R.string.lang_hin, R.string.lang_eng};

    private TextToSpeech tts;
    private boolean ttsReady;
    private String pendingText;
    private Bundle pendingParams;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
    }

    @Override
    protected void onResume() {
        super.onResume();
        VoiceStore.scan();
        build();
    }

    @Override
    protected void onDestroy() {
        if (tts != null) tts.shutdown();
        super.onDestroy();
    }

    private void build() {
        LinearLayout col = Ui.page(this, getString(R.string.app_name));

        Ui.section(col, getString(R.string.sec_online));
        final boolean online = Prefs.online(this);
        Ui.row(col, getString(R.string.online_title), getString(online ? R.string.online_on : R.string.online_off),
                new View.OnClickListener() {
                    @Override public void onClick(View view) {
                        Prefs.setOnline(SettingsActivity.this, !online);
                        build();
                    }
                });
        if (online) {
            for (int i = 0; i < LANGS.length; i++) {
                final String lang = LANGS[i];
                Ui.row(col, getString(LANG_NAMES[i]), CloudVoices.label(Prefs.onlineVoice(this, lang)), new View.OnClickListener() {
                    @Override public void onClick(View view) { pickOnline(lang); }
                });
            }
        }

        Ui.section(col, getString(R.string.sec_offline));
        for (int i = 0; i < LANGS.length; i++) {
            final String lang = LANGS[i];
            final Voice v = VoiceStore.forLang(this, lang);
            final List<Voice> all = VoiceStore.ofLang(lang);
            String sub = v == null ? getString(R.string.not_installed) : v.name;
            Ui.row(col, getString(LANG_NAMES[i]), sub, v == null ? null : new View.OnClickListener() {
                @Override public void onClick(View view) {
                    if (all.size() > 1) pickVoice(lang, all, v);
                    else playSample(v, -1);
                }
            });
        }
        final Voice bn = VoiceStore.forLang(this, Script.BEN);
        if (bn != null && bn.numSpeakers > 1) {
            Ui.row(col, getString(R.string.speaker), getString(R.string.speaker_n, Prefs.speaker(this, bn)),
                    new View.OnClickListener() {
                        @Override public void onClick(View view) { pickSpeaker(bn); }
                    });
        }
        String fb = Prefs.defaultLang(this);
        Ui.row(col, getString(R.string.fallback_lang), langLabel(fb) + " · " + getString(R.string.fallback_lang_hint),
                new View.OnClickListener() {
                    @Override public void onClick(View view) { pickFallback(); }
                });

        Ui.section(col, getString(R.string.sec_speed));
        speed(col);
        final boolean split = Prefs.splitClauses(this);
        Ui.row(col, getString(R.string.split_title), getString(split ? R.string.split_on : R.string.split_off),
                new View.OnClickListener() {
                    @Override public void onClick(View view) {
                        Prefs.setSplitClauses(SettingsActivity.this, !split);
                        build();
                    }
                });

        Ui.section(col, getString(R.string.sec_test));
        test(col);

        Ui.section(col, getString(R.string.sec_audiobook));
        Ui.row(col, R.drawable.ic_book, getString(R.string.make_audiobook), getString(R.string.make_audiobook_hint),
                new View.OnClickListener() {
                    @Override public void onClick(View view) { startActivity(new Intent(SettingsActivity.this, AudiobookActivity.class)); }
                });

        Ui.section(col, getString(R.string.sec_packs));
        packs(col);
        Ui.row(col, R.drawable.ic_folder, getString(R.string.add_voices), getString(R.string.add_voices_hint),
                new View.OnClickListener() {
                    @Override public void onClick(View view) { startActivity(new Intent(SettingsActivity.this, InstallVoiceDataActivity.class)); }
                });
        Ui.note(col, getString(R.string.about_rtf));
    }

    private String langLabel(String l) {
        for (int i = 0; i < LANGS.length; i++) if (LANGS[i].equals(l)) return getString(LANG_NAMES[i]);
        return getString(R.string.lang_auto);
    }

    private void pickVoice(final String lang, final List<Voice> all, Voice cur) {
        CharSequence[] names = new CharSequence[all.size()];
        int checked = 0;
        for (int i = 0; i < names.length; i++) {
            names[i] = all.get(i).name;
            if (all.get(i) == cur) checked = i;
        }
        Ui.choose(this, getString(LANG_NAMES[indexOf(lang)]), names, checked, new DialogInterface.OnClickListener() {
            @Override public void onClick(DialogInterface d, int which) {
                Prefs.setVoiceFor(SettingsActivity.this, lang, all.get(which).id);
                build();
            }
        });
    }

    private static int indexOf(String lang) {
        for (int i = 0; i < LANGS.length; i++) if (LANGS[i].equals(lang)) return i;
        return 2;
    }

    /** Speaker list, each with its own Play sample button. */
    private void pickSpeaker(final Voice v) {
        int[] sids = v.speakers.length > 0 ? v.speakers : range(v.numSpeakers);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Ui.dp(this, 16), Ui.dp(this, 8), Ui.dp(this, 16), 0);
        final AlertDialog[] dlg = new AlertDialog[1];
        int chosen = Prefs.speaker(this, v);
        for (final int sid : sids) {
            LinearLayout r = Ui.hrow(box);
            TextView name = new TextView(this);
            name.setText(getString(R.string.speaker_n, sid) + (sid == chosen ? "  ✓" : ""));
            name.setTextColor(getColor(sid == chosen ? R.color.accent : R.color.text));
            name.setTextSize(15);
            name.setMinHeight(Ui.dp(this, 48));
            name.setGravity(android.view.Gravity.CENTER_VERTICAL);
            name.setBackgroundResource(R.drawable.row_bg);
            name.setPadding(Ui.dp(this, 8), 0, Ui.dp(this, 8), 0);
            name.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View view) {
                    Prefs.setSpeaker(SettingsActivity.this, v, sid);
                    if (dlg[0] != null) dlg[0].dismiss();
                    build();
                }
            });
            r.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
            Ui.button2(r, getString(R.string.play_sample), new View.OnClickListener() {
                @Override public void onClick(View view) { playSample(v, sid); }
            });
        }
        android.widget.ScrollView sv = new android.widget.ScrollView(this);
        sv.addView(box);
        dlg[0] = Ui.show(new AlertDialog.Builder(this).setTitle(R.string.speaker).setView(sv));
    }

    /** Online voices of one language, each with its own Play sample button. */
    private void pickOnline(final String lang) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Ui.dp(this, 16), Ui.dp(this, 8), Ui.dp(this, 16), 0);
        final AlertDialog[] dlg = new AlertDialog[1];
        String chosen = Prefs.onlineVoice(this, lang);
        for (final String name : CloudVoices.of(lang)) {
            LinearLayout r = Ui.hrow(box);
            TextView t = new TextView(this);
            t.setText(CloudVoices.label(name) + (name.equals(chosen) ? "  ✓" : ""));
            t.setTextColor(getColor(name.equals(chosen) ? R.color.accent : R.color.text));
            t.setTextSize(15);
            t.setMinHeight(Ui.dp(this, 48));
            t.setGravity(android.view.Gravity.CENTER_VERTICAL);
            t.setBackgroundResource(R.drawable.row_bg);
            t.setPadding(Ui.dp(this, 8), 0, Ui.dp(this, 8), 0);
            t.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View view) {
                    Prefs.setOnlineVoice(SettingsActivity.this, lang, name);
                    if (dlg[0] != null) dlg[0].dismiss();
                    build();
                }
            });
            r.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
            Ui.button2(r, getString(R.string.play_sample), new View.OnClickListener() {
                @Override public void onClick(View view) { playOnline(name, lang); }
            });
        }
        android.widget.ScrollView sv = new android.widget.ScrollView(this);
        sv.addView(box);
        dlg[0] = Ui.showCancel(new AlertDialog.Builder(this).setTitle(LANG_NAMES[indexOf(lang)]).setView(sv));
    }

    private static int[] range(int n) {
        int[] r = new int[n];
        for (int i = 0; i < n; i++) r[i] = i;
        return r;
    }

    private void pickFallback() {
        final String[] codes = {null, Script.BEN, Script.HIN, Script.ENG};
        CharSequence[] names = {getString(R.string.lang_auto), getString(R.string.lang_ben),
                getString(R.string.lang_hin), getString(R.string.lang_eng)};
        String cur = Prefs.defaultLang(this);
        int checked = 0;
        for (int i = 1; i < codes.length; i++) if (codes[i].equals(cur)) checked = i;
        Ui.choose(this, getString(R.string.fallback_lang), names, checked, new DialogInterface.OnClickListener() {
            @Override public void onClick(DialogInterface d, int which) {
                Prefs.setDefaultLang(SettingsActivity.this, codes[which]);
                build();
            }
        });
    }

    private void speed(LinearLayout col) {
        final TextView label = Ui.row(col, getString(R.string.speed_hint), getString(R.string.speed_value, Prefs.rate(this)), null);
        SeekBar sb = new SeekBar(this);
        sb.setMax(150);                      // 50 % … 200 %
        sb.setProgress(Prefs.rate(this) - 50);
        sb.setMinimumHeight(Ui.dp(this, 48));
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean user) {
                int r = 50 + Math.round(p / 5f) * 5;
                label.setText(getString(R.string.speed_value, r));
                if (user) Prefs.setRate(SettingsActivity.this, r);
            }
            @Override public void onStartTrackingTouch(SeekBar s) { }
            @Override public void onStopTrackingTouch(SeekBar s) { }
        });
        col.addView(sb, new LinearLayout.LayoutParams(-1, Ui.dp(this, 48)));
    }

    private void test(LinearLayout col) {
        final EditText et = new EditText(this);
        et.setHint(R.string.test_hint);
        et.setText(getString(R.string.test_default));
        et.setTextColor(getColor(R.color.text));
        et.setHintTextColor(getColor(R.color.text_dim));
        et.setBackgroundResource(R.drawable.field_bg);
        et.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10));
        et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        et.setMinLines(2);
        col.addView(et, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout r = Ui.hrow(col);
        Ui.button(r, getString(R.string.speak), new View.OnClickListener() {
            @Override public void onClick(View view) { say(et.getText().toString(), null); }
        });
        Ui.button2(r, getString(R.string.stop), new View.OnClickListener() {
            @Override public void onClick(View view) { if (tts != null) tts.stop(); }
        });
    }

    private void packs(LinearLayout col) {
        for (final Voice v : VoiceStore.all()) {
            final TextView sub = Ui.row(col, R.drawable.ic_voice, v.name, v.licence, new View.OnClickListener() {
                @Override public void onClick(View view) { packDialog(v); }
            });
            new Thread(new Runnable() {
                @Override public void run() {
                    final String s = getString(R.string.pack_detail, Ui.size(v.sizeBytes()), v.licence);
                    runOnUiThread(new Runnable() { @Override public void run() { Ui.setSub(sub, s); } });
                }
            }, "voice-size").start();
        }
    }

    private void packDialog(final Voice v) {
        String msg = getString(R.string.pack_rate, v.sampleRate, v.numSpeakers) + "\n"
                + getString(R.string.pack_licence, v.licence) + "\n"
                + getString(R.string.pack_folder, v.dir.getAbsolutePath());
        AlertDialog.Builder b = new AlertDialog.Builder(this).setTitle(v.name).setMessage(msg)
                .setNeutralButton(R.string.play_sample, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) { playSample(v, -1); }
                })
                .setPositiveButton(R.string.delete, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) { confirmDelete(v); }
                });
        Ui.show(b);
    }

    private void confirmDelete(final Voice v) {
        AlertDialog.Builder b = new AlertDialog.Builder(this).setMessage(getString(R.string.pack_delete_q, v.name))
                .setPositiveButton(R.string.delete, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        new Thread(new Runnable() {
                            @Override public void run() {
                                Engine.get(SettingsActivity.this).unload(v.id);
                                RenderCache.clear();
                                VoiceStore.delete(v);
                                runOnUiThread(new Runnable() { @Override public void run() { build(); } });
                            }
                        }, "voice-delete").start();
                    }
                });
        Ui.show(b);
    }

    // --- speaking through the system API, as any app would ---------------------------------------

    private void playSample(Voice v, int sid) {
        Bundle p = new Bundle();
        p.putString(BidhataTtsService.EXTRA_VOICE, v.id);
        if (sid >= 0) p.putInt(BidhataTtsService.EXTRA_SPEAKER, sid);
        if (!Engine.get(this).isLoaded(v.id)) Toast.makeText(this, R.string.first_sample_slow, Toast.LENGTH_LONG).show();
        say(GetSampleTextActivity.sample(v.lang), p);
    }

    private void playOnline(String name, String lang) {
        if (!Cloud.get(this).connected()) {
            Toast.makeText(this, R.string.online_not_connected, Toast.LENGTH_SHORT).show();
            return;
        }
        Bundle p = new Bundle();
        p.putString(BidhataTtsService.EXTRA_CLOUD_VOICE, name);
        say(GetSampleTextActivity.sample(lang), p);
    }

    private void say(String text, Bundle params) {
        if (tts == null) {
            pendingText = text;
            pendingParams = params;
            tts = new TextToSpeech(getApplicationContext(), new TextToSpeech.OnInitListener() {
                @Override public void onInit(int status) {
                    if (status != TextToSpeech.SUCCESS) {
                        Toast.makeText(SettingsActivity.this, R.string.tts_unavailable, Toast.LENGTH_SHORT).show();
                        tts = null;
                        return;
                    }
                    ttsReady = true;
                    if (pendingText != null) speakNow(pendingText, pendingParams);
                    pendingText = null;
                }
            }, getPackageName());
            return;
        }
        if (!ttsReady) { pendingText = text; pendingParams = params; return; }
        speakNow(text, params);
    }

    private void speakNow(String text, Bundle params) {
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, params == null ? new Bundle() : params, "test");
    }
}
