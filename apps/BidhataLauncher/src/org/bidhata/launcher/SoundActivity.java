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
 * Sound: find your headphones in the AutoEQ database and apply the correction to JamesDSP for
 * wired, Bluetooth or the speaker. The actual write into JamesDSP is done by the q5_autoeq
 * service (root), see rootdir/bin/q5_autoeq.sh.
 */
public class SoundActivity extends Activity {

    private EditText query;
    private ListView list;
    private TextView status, current;
    private RadioGroup output;
    private List<AutoEq.Entry> all;
    private final List<AutoEq.Entry> shown = new ArrayList<>();
    private SharedPreferences prefs;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_sound);
        prefs = getSharedPreferences("autoeq", MODE_PRIVATE);

        query = (EditText) findViewById(R.id.ae_query);
        list = (ListView) findViewById(R.id.ae_list);
        status = (TextView) findViewById(R.id.ae_status);
        current = (TextView) findViewById(R.id.ae_current);
        output = (RadioGroup) findViewById(R.id.ae_output);

        // start on whatever the sound is going to right now
        AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        output.check(am.isBluetoothA2dpOn() ? R.id.ae_bt : am.isWiredHeadsetOn() ? R.id.ae_wired : R.id.ae_wired);
        output.setOnCheckedChangeListener(new RadioGroup.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(RadioGroup g, int id) { showCurrent(); showLimit(); }
        });

        list.setAdapter(adapter);
        list.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override public void onItemClick(AdapterView<?> p, View v, int pos, long id) { apply(shown.get(pos)); }
        });
        query.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) { filter(); }
        });
        findViewById(R.id.ae_off).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { turnOff(); }
        });
        findViewById(R.id.ae_advanced).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Intent i = getPackageManager().getLaunchIntentForPackage("james.dsp");
                if (i != null) startActivity(i);
            }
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

        showCurrent();
        loadIndex(false);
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
        new android.app.AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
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
                            p.put("eq", prefs.getString("active." + outputKey(), ""));
                            String lim = sysprop("persist.bidhata.vollimit." + limitOutput());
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
        new android.app.AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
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
        final String out = p.optString("out", "headset");
        final String eq = p.optString("eq", "");
        final int limitPct = p.optInt("limit", 100);
        output.check("bluetooth".equals(out) ? R.id.ae_bt : "speaker".equals(out) ? R.id.ae_speaker : R.id.ae_wired);
        new AsyncTask<Void, Void, Boolean>() {
            @Override protected Boolean doInBackground(Void... v) {
                if (eq.isEmpty()) return true;
                try {
                    File dir = new File(Environment.getExternalStorageDirectory(), "Bidhata/AutoEQ");
                    File saved = new File(dir, eq.replace('/', '-') + ".txt");
                    if (!saved.isFile()) return false;
                    byte[] b = new byte[(int) saved.length()];
                    java.io.FileInputStream in = new java.io.FileInputStream(saved);
                    try { int n = 0; while (n < b.length) { int r = in.read(b, n, b.length - n); if (r < 0) break; n += r; } }
                    finally { in.close(); }
                    write(new File(dir, "current.txt"), new String(b, "UTF-8").trim());
                    return true;
                } catch (Exception e) {
                    return false;
                }
            }
            @Override protected void onPostExecute(Boolean ok) {
                if (!ok) { status.setText(getString(R.string.profile_missing, eq)); return; }
                if (eq.isEmpty()) {
                    request(out + ":off");
                    prefs.edit().remove("active." + out).apply();
                } else {
                    request(out);
                    prefs.edit().putString("active." + out, eq).apply();
                }
                String limOut = "bluetooth".equals(out) ? "bt" : "speaker".equals(out) ? "speaker" : "wired";
                Root.request("vollimit:" + limOut + ":" + limitPct);
                showCurrent();
                showLimit();
                status.setText(getString(R.string.profile_applied, p.optString("name"),
                        eq.isEmpty() ? getString(R.string.ae_off) : eq,
                        limitPct >= 100 ? getString(R.string.vol_nolimit) : limitPct + "%"));
            }
        }.execute();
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
                String key = "persist.bidhata.vollimit." + limitOutput();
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
        String now = sysprop("persist.bidhata.vollimit." + limitOutput());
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

    private void showCurrent() {
        String name = prefs.getString("active." + outputKey(), null);
        current.setText(name != null ? getString(R.string.ae_active, name) : getString(R.string.ae_none));
    }

    private void loadIndex(final boolean force) {
        loading = true;
        lastTry = System.currentTimeMillis();
        status.setText(R.string.ae_loading);
        new AsyncTask<Void, Void, List<AutoEq.Entry>>() {
            String error;
            @Override protected List<AutoEq.Entry> doInBackground(Void... v) {
                try { return AutoEq.index(getCacheDir(), force); }
                catch (Exception e) { error = e.getMessage(); return null; }
            }
            @Override protected void onPostExecute(List<AutoEq.Entry> r) {
                loading = false;
                if (r == null) { status.setText(getString(R.string.ae_offline, error)); return; }
                all = r;
                status.setText(getString(R.string.ae_count, r.size()));
                filter();
            }
        }.execute();
    }

    private boolean loading;
    private long lastTry;

    private void filter() {
        // opened before Wi-Fi was up: try again as soon as the user starts typing
        if (all == null && !loading && System.currentTimeMillis() - lastTry > 5000) loadIndex(false);
        shown.clear();
        String q = query.getText().toString();
        if (all != null && q.trim().length() >= 2) shown.addAll(AutoEq.search(all, q, 60));
        adapter.notifyDataSetChanged();
    }

    private void apply(final AutoEq.Entry e) {
        final String out = outputKey();
        status.setText(getString(R.string.ae_fetching, e.name));
        new AsyncTask<Void, Void, String>() {
            String error;
            @Override protected String doInBackground(Void... v) {
                try {
                    String geq = AutoEq.fetchGraphicEq(e);
                    File dir = new File(Environment.getExternalStorageDirectory(), "Bidhata/AutoEQ");
                    dir.mkdirs();
                    // keep a copy per headphone (works offline later), plus the one to apply
                    write(new File(dir, e.name.replace('/', '-') + ".txt"), geq);
                    write(new File(dir, "current.txt"), geq);
                    return geq;
                } catch (Exception ex) {
                    error = ex.getMessage();
                    return null;
                }
            }
            @Override protected void onPostExecute(String geq) {
                if (geq == null) { status.setText(getString(R.string.ae_failed, error)); return; }
                request(out);
                prefs.edit().putString("active." + out, e.name).apply();
                showCurrent();
                status.setText(getString(R.string.ae_applied, e.name));
            }
        }.execute();
    }

    private void turnOff() {
        String out = outputKey();
        request(out + ":off");
        prefs.edit().remove("active." + out).apply();
        showCurrent();
        status.setText(R.string.ae_turned_off);
    }

    private static void request(String target) {
        Root.request(target);
    }

    private static void write(File f, String s) throws java.io.IOException {
        FileOutputStream o = new FileOutputStream(f);
        try { o.write((s + "\n").getBytes("UTF-8")); } finally { o.close(); }
    }

    private final BaseAdapter adapter = new BaseAdapter() {
        @Override public int getCount() { return shown.size(); }
        @Override public Object getItem(int i) { return shown.get(i); }
        @Override public long getItemId(int i) { return i; }
        @Override public View getView(int i, View v, ViewGroup parent) {
            if (v == null) v = getLayoutInflater().inflate(R.layout.ae_row, parent, false);
            AutoEq.Entry e = shown.get(i);
            ((TextView) v.findViewById(R.id.ae_name)).setText(e.name);
            ((TextView) v.findViewById(R.id.ae_source)).setText(e.source);
            return v;
        }
    };
}
