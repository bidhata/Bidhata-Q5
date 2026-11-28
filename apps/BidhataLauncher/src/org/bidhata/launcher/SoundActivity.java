package org.bidhata.launcher;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.media.AudioManager;
import android.os.AsyncTask;
import android.os.Bundle;
import android.os.Environment;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.RadioGroup;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * Sound: the system side of audio — maximum volume per output, headphone profiles, sleep timer,
 * Bluetooth codec. The equalizer, AutoEQ and bass boost are set in Bidhata Player, one tap away
 * from here, and apply to every app (SystemEq).
 */
public class SoundActivity extends Activity {

    private TextView status;
    private RadioGroup output;
    private SharedPreferences prefs;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_sound);
        prefs = getSharedPreferences("autoeq", MODE_PRIVATE);

        status = (TextView) findViewById(R.id.ae_status);
        findViewById(R.id.player_sound).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                try {
                    startActivity(new Intent("org.bidhata.player.action.SOUND_SETTINGS"));
                } catch (RuntimeException e) {
                    // not installed, or an older player that doesn't offer the page
                    status.setText(R.string.player_sound_missing);
                }
            }
        });
        output = (RadioGroup) findViewById(R.id.ae_output);

        // start on whatever the sound is going to right now
        AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        output.check(am.isBluetoothA2dpOn() ? R.id.ae_bt : am.isWiredHeadsetOn() ? R.id.ae_wired : R.id.ae_wired);
        output.setOnCheckedChangeListener(new RadioGroup.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(RadioGroup g, int id) { showLimit(); }
        });

        setupLimit();
        setupSleep();
        setupProfiles();

        android.widget.Switch wiredBt = (android.widget.Switch) findViewById(R.id.wired_bt);
        wiredBt.setChecked(Modules.isEnabled(this, WiredBluetooth.ID));
        wiredBt.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(android.widget.CompoundButton b, boolean on) {
                Modules.setEnabled(SoundActivity.this, WiredBluetooth.ID, on);
            }
        });

        setupCodec(R.id.bt_codec, R.array.bt_codec_names, "persist.bt.a2dp.codec",
                new String[] { "auto", "ldac", "aac", "sbc" });
        setupCodec(R.id.ldac_quality, R.array.ldac_quality_names, "persist.bt.ldac.quality",
                new String[] { "abr", "hq", "sq", "mq" });

    }

    @Override
    protected void onResume() {
        super.onResume();
        String[] perms = { android.Manifest.permission.WRITE_EXTERNAL_STORAGE };
        if (checkSelfPermission(perms[0]) != PackageManager.PERMISSION_GRANTED) requestPermissions(perms, 3);
    }

    /** A spinner bound to one of the Bluetooth stack's persist.bt.* settings (written by root). */
    private void setupCodec(int id, int names, final String prop, final String[] values) {
        android.widget.Spinner sp = (android.widget.Spinner) findViewById(id);
        android.widget.ArrayAdapter<CharSequence> ad = android.widget.ArrayAdapter.createFromResource(
                this, names, android.R.layout.simple_spinner_item);
        ad.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        sp.setAdapter(ad);
        String cur = sysprop(prop);
        int sel = 0;
        for (int i = 0; i < values.length; i++) if (values[i].equals(cur)) sel = i;
        sp.setSelection(sel, false);
        sp.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long rowId) {
                if (values[pos].equals(sysprop(prop))) return;
                Root.request("btprop:" + prop + "=" + values[pos]);
                status.setText(R.string.bt_reconnect);
            }
            @Override public void onNothingSelected(AdapterView<?> p) {}
        });
    }

    private static String sysprop(String key) {
        try {
            Class<?> sp = Class.forName("android.os.SystemProperties");
            Object v = sp.getMethod("get", String.class, String.class).invoke(null, key, "");
            return v != null ? v.toString() : "";
        } catch (Exception e) {
            return "";
        }
    }

    // ---- headphone profiles: an output, its AutoEQ choice and its max volume, under one name ----

    private android.widget.Spinner profiles;
    private boolean profileReset;

    private org.json.JSONArray loadProfiles() {
        try { return new org.json.JSONArray(prefs.getString("profiles", "[]")); }
        catch (org.json.JSONException e) { return new org.json.JSONArray(); }
    }

    private void setupProfiles() {
        profiles = (android.widget.Spinner) findViewById(R.id.profile);
        fillProfiles();
        profiles.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long rowId) {
                if (profileReset) { profileReset = false; return; }
                org.json.JSONArray all = loadProfiles();
                int n = all.length();
                if (pos == 0) return;
                if (pos <= n) applyProfile(all.optJSONObject(pos - 1));
                else if (pos == n + 1) askSaveProfile();
                else askDeleteProfile();
                profileReset = true;
                profiles.setSelection(0, false);
            }
            @Override public void onNothingSelected(AdapterView<?> p) {}
        });
    }

    private void fillProfiles() {
        org.json.JSONArray all = loadProfiles();
        java.util.List<String> items = new ArrayList<>();
        items.add(getString(R.string.profile_pick));
        for (int i = 0; i < all.length(); i++) items.add(all.optJSONObject(i).optString("name"));
        items.add(getString(R.string.profile_save));
        if (all.length() > 0) items.add(getString(R.string.profile_delete));
        android.widget.ArrayAdapter<String> ad = new android.widget.ArrayAdapter<>(this,
                android.R.layout.simple_spinner_item, items);
        ad.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        profiles.setAdapter(ad);
    }

    private void askSaveProfile() {
        final android.widget.EditText name = new android.widget.EditText(this);
        name.setHint(R.string.profile_name_hint);
        name.setSingleLine(true);
        new android.app.AlertDialog.Builder(this, R.style.Theme_Bidhata_Dialog)
                .setTitle(R.string.profile_save).setView(name)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        String n = name.getText().toString().trim();
                        if (n.isEmpty()) return;
                        try {
                            org.json.JSONObject p = new org.json.JSONObject();
                            p.put("name", n);
                            p.put("out", outputKey());
                            String lim = sysprop("persist.bidhata.vlim." + limitOutput());
                            p.put("limit", lim.isEmpty() ? 100 : Integer.parseInt(lim));
                            org.json.JSONArray all = loadProfiles();
                            all.put(p);
                            prefs.edit().putString("profiles", all.toString()).apply();
                            fillProfiles();
                        } catch (Exception e) {
                            status.setText(String.valueOf(e.getMessage()));
                        }
                    }
                }).show();
    }

    private void askDeleteProfile() {
        final org.json.JSONArray all = loadProfiles();
        CharSequence[] names = new CharSequence[all.length()];
        for (int i = 0; i < names.length; i++) names[i] = all.optJSONObject(i).optString("name");
        new android.app.AlertDialog.Builder(this, R.style.Theme_Bidhata_Dialog)
                .setTitle(R.string.profile_delete)
                .setItems(names, new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int which) {
                        org.json.JSONArray keep = new org.json.JSONArray();
                        for (int i = 0; i < all.length(); i++) if (i != which) keep.put(all.optJSONObject(i));
                        prefs.edit().putString("profiles", keep.toString()).apply();
                        fillProfiles();
                    }
                }).show();
    }

    /** Switches the profile's output to it: AutoEQ from the saved copy (works offline) and max volume. */
    private void applyProfile(final org.json.JSONObject p) {
        if (p == null) return;
        String out = p.optString("out", "headset");
        int limitPct = p.optInt("limit", 100);
        output.check("bluetooth".equals(out) ? R.id.ae_bt : "speaker".equals(out) ? R.id.ae_speaker : R.id.ae_wired);
        String limOut = "bluetooth".equals(out) ? "bt" : "speaker".equals(out) ? "speaker" : "wired";
        Root.request("vollimit:" + limOut + ":" + limitPct);
        showLimit();
        status.setText(getString(R.string.profile_applied_limit, p.optString("name"),
                limitPct >= 100 ? getString(R.string.vol_nolimit) : limitPct + "%"));
    }

    private static final int[] SLEEP_MIN = { 0, 15, 30, 45, 60, 90 };
    private boolean sleepReset;

    /** Sleep timer row: picking a time starts it, Off cancels it; the label shows when it ends. */
    private void setupSleep() {
        final android.widget.Spinner sp = (android.widget.Spinner) findViewById(R.id.sleep_timer);
        final TextView label = (TextView) findViewById(R.id.sleep_label);
        android.widget.ArrayAdapter<CharSequence> ad = android.widget.ArrayAdapter.createFromResource(
                this, R.array.sleep_names, android.R.layout.simple_spinner_item);
        ad.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        sp.setAdapter(ad);
        sp.setSelection(0, false);
        showSleep(label);
        sp.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long rowId) {
                if (sleepReset) { sleepReset = false; return; }   // our own reset below, not the user
                if (pos == 0 && SleepTimer.ends(SoundActivity.this) == 0) return;
                SleepTimer.set(SoundActivity.this, SLEEP_MIN[pos]);
                showSleep(label);
                if (pos != 0) {
                    // the label says it's running; the spinner goes back to being just the picker
                    sleepReset = true;
                    sp.setSelection(0, false);
                }
            }
            @Override public void onNothingSelected(AdapterView<?> p) {}
        });
    }

    private void showSleep(TextView label) {
        long ends = SleepTimer.ends(this);
        label.setText(ends == 0 ? getString(R.string.sleep_timer) : getString(R.string.sleep_until,
                android.text.format.DateFormat.getTimeFormat(this).format(new java.util.Date(ends))));
    }

    private static final int[] LIMITS = { 100, 90, 80, 70, 60, 50, 40, 30 };
    private android.widget.Spinner limit;

    /** Max volume: one ceiling per output, enforced inside Android's volume handling. */
    private void setupLimit() {
        limit = (android.widget.Spinner) findViewById(R.id.vol_limit);
        android.widget.ArrayAdapter<CharSequence> ad = android.widget.ArrayAdapter.createFromResource(
                this, R.array.vol_limit_names, android.R.layout.simple_spinner_item);
        ad.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        limit.setAdapter(ad);
        showLimit();
        limit.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long rowId) {
                String key = "persist.bidhata.vlim." + limitOutput();
                String now = sysprop(key);
                int cur = now.isEmpty() ? 100 : Integer.parseInt(now);
                if (cur == LIMITS[pos]) return;
                Root.request("vollimit:" + limitOutput() + ":" + LIMITS[pos]);
            }
            @Override public void onNothingSelected(AdapterView<?> p) {}
        });
    }

    private void showLimit() {
        if (limit == null) return;
        String now = sysprop("persist.bidhata.vlim." + limitOutput());
        int cur;
        try { cur = now.isEmpty() ? 100 : Integer.parseInt(now); } catch (NumberFormatException e) { cur = 100; }
        int sel = 0;
        for (int i = 0; i < LIMITS.length; i++) if (LIMITS[i] >= cur) sel = i;
        limit.setSelection(sel, false);
    }

    private String limitOutput() {
        int id = output.getCheckedRadioButtonId();
        return id == R.id.ae_bt ? "bt" : id == R.id.ae_speaker ? "speaker" : "wired";
    }

    private String outputKey() {
        int id = output.getCheckedRadioButtonId();
        return id == R.id.ae_bt ? "bluetooth" : id == R.id.ae_speaker ? "speaker" : "headset";
    }
}
