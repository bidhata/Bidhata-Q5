package org.bidhata.player;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * The equalizer: a 10-band graphic EQ and a parametric one (up to 31 filters), each with its own
 * preamp so switching modes never leaves an AutoEQ preamp on a flat graphic EQ.
 * Saved as JSON under "sound.eq"; presets use Flick's preset keys so files move between the two.
 */
final class SoundEq {

    static final float[] FREQS = { 32, 64, 125, 250, 500, 1000, 2000, 4000, 8000, 16000 };
    static final String[] FREQ_LABELS = { "32", "64", "125", "250", "500", "1k", "2k", "4k", "8k", "16k" };
    static final float GRAPHIC_Q = 1.41f;
    static final float GRAPHIC_MAX = 12f;
    static final int MAX_BANDS = 31;
    static final float MAX_PREAMP = 24f;

    static final String KEY = "sound.eq";
    static final String KEY_USER = "sound.eq.user";

    boolean enabled;
    boolean parametric;
    float graphicPreamp, paramPreamp;
    final float[] gains = new float[10];
    final ArrayList<SoundBand> bands = new ArrayList<>();
    /** preset shown on screen, per mode; edited = changed since it was loaded */
    String graphicName = "", paramName = "";
    boolean graphicEdited, paramEdited;
    /** catalogue id when the parametric bands came from AutoEQ */
    String autoEqId = "";

    private static float finite(float v) { return Float.isNaN(v) || Float.isInfinite(v) ? 0 : v; }

    float preamp() { return parametric ? paramPreamp : graphicPreamp; }

    String name() { return parametric ? paramName : graphicName; }

    boolean edited() { return parametric ? paramEdited : graphicEdited; }

    /** The curve no longer matches the preset it came from. */
    void markEdited() {
        if (parametric) paramEdited = true; else graphicEdited = true;
    }

    void setPreamp(float db) {
        db = Math.max(-MAX_PREAMP, Math.min(MAX_PREAMP, db));
        if (parametric) paramPreamp = db; else graphicPreamp = db;
    }

    // ---- what the engine gets ----

    /** An immutable snapshot for the engine thread. */
    static final class Spec {
        final boolean enabled;
        final float preamp;
        final int[] types;
        final float[] freqs, gains, qs;

        Spec(boolean enabled, float preamp, int[] types, float[] freqs, float[] gains, float[] qs) {
            this.enabled = enabled; this.preamp = preamp;
            this.types = types; this.freqs = freqs; this.gains = gains; this.qs = qs;
        }
    }

    static final Spec OFF = new Spec(false, 0f, new int[0], new float[0], new float[0], new float[0]);

    Spec spec() {
        List<SoundBand> list = activeBands();
        int n = list.size();
        int[] t = new int[n];
        float[] f = new float[n], g = new float[n], q = new float[n];
        for (int i = 0; i < n; i++) {
            SoundBand b = list.get(i);
            t[i] = b.type; f[i] = b.freq; g[i] = b.gain; q[i] = b.q;
        }
        return new Spec(enabled, preamp(), t, f, g, q);
    }

    /** The filters that actually run: graphic bands at 0 dB are left out (they do nothing). */
    List<SoundBand> activeBands() {
        ArrayList<SoundBand> out = new ArrayList<>();
        if (parametric) {
            for (SoundBand b : bands) if (b.on && out.size() < MAX_BANDS) out.add(b);
        } else {
            for (int i = 0; i < 10; i++) {
                if (gains[i] != 0f) out.add(new SoundBand(SoundBand.PEAKING, FREQS[i], gains[i], GRAPHIC_Q));
            }
        }
        return out;
    }

    /** Highest boost of the combined curve: the preamp that keeps it from clipping is minus this. */
    static float peakDb(List<SoundBand> list) {
        double max = 0;
        for (int i = 0; i <= 120; i++) {
            double f = 20 * Math.pow(1000, i / 120.0);
            double sum = 0;
            for (SoundBand b : list) sum += b.responseDb(f, 48000);
            if (sum > max) max = sum;
        }
        return (float) max;
    }

    // ---- storage ----

    private static SoundEq cached;

    /** The current EQ (main thread: screens edit this instance, then save()). */
    static SoundEq get(Context c) {
        if (cached == null) cached = load(c);
        return cached;
    }

    /** Forget the in-memory EQ (after a reset of the saved one). */
    static void reset() { cached = null; }

    /** A fresh copy from the settings (engine thread). */
    static SoundEq load(Context c) {
        SoundEq e = new SoundEq();
        String s = Prefs.get(c).getString(KEY, null);
        if (s != null) {
            try {
                JSONObject o = new JSONObject(s);
                e.enabled = o.optBoolean("enabled", false);
                e.parametric = "parametric".equals(o.optString("mode"));
                e.graphicPreamp = finite((float) o.optDouble("graphicPreampDb", 0));
                e.paramPreamp = finite((float) o.optDouble("parametricPreampDb", 0));
                readGains(o, e.gains);
                readBands(o, e.bands);
                e.graphicName = o.optString("graphicName", "");
                e.paramName = o.optString("parametricName", "");
                e.graphicEdited = o.optBoolean("graphicEdited", false);
                e.paramEdited = o.optBoolean("parametricEdited", false);
                e.autoEqId = o.optString("autoeq", "");
            } catch (JSONException ignored) {
                // a damaged setting falls back to a flat, switched-off EQ
            }
        }
        return e;
    }

    void save(Context c) {
        try {
            JSONObject o = new JSONObject();
            o.put("enabled", enabled);
            o.put("mode", parametric ? "parametric" : "graphic");
            o.put("graphicPreampDb", (double) graphicPreamp);
            o.put("parametricPreampDb", (double) paramPreamp);
            o.put("graphicGainsDb", gainsJson(gains));
            o.put("parametricBands", bandsJson(bands));
            o.put("graphicName", graphicName);
            o.put("parametricName", paramName);
            o.put("graphicEdited", graphicEdited);
            o.put("parametricEdited", paramEdited);
            o.put("autoeq", autoEqId);
            Prefs.get(c).edit().putString(KEY, o.toString()).apply();
        } catch (JSONException ignored) { }
    }

    // ---- presets ----

    /** A saved EQ curve for one mode. */
    static final class Preset {
        String name;
        final boolean parametric;
        final float preamp;
        final float[] gains;
        final List<SoundBand> bands;

        Preset(String name, float preamp, float[] gains) {
            this.name = name; this.parametric = false; this.preamp = preamp; this.gains = gains; this.bands = null;
        }

        Preset(String name, float preamp, List<SoundBand> bands) {
            this.name = name; this.parametric = true; this.preamp = preamp; this.gains = null; this.bands = bands;
        }

        JSONObject toJson() throws JSONException {
            JSONObject o = new JSONObject();
            o.put("name", name);
            o.put("mode", parametric ? "parametric" : "graphic");
            o.put("preampDb", (double) preamp);
            o.put("graphicGainsDb", gainsJson(parametric ? new float[10] : gains));
            o.put("parametricBands", bandsJson(parametric ? bands : new ArrayList<SoundBand>()));
            o.put("enabled", true);
            return o;
        }

        static Preset fromJson(JSONObject o) {
            String name = o.optString("name", "Preset");
            float pre = (float) Math.max(-MAX_PREAMP, Math.min(MAX_PREAMP, o.optDouble("preampDb", 0)));
            if (Float.isNaN(pre)) pre = 0; // "NaN" in an imported file

            if ("parametric".equals(o.optString("mode"))) {
                ArrayList<SoundBand> b = new ArrayList<>();
                readBands(o, b);
                return new Preset(name, pre, b);
            }
            float[] g = new float[10];
            readGains(o, g);
            return new Preset(name, pre, g);
        }
    }

    /** Load a preset into the EQ (switches to its mode and turns the EQ on). */
    void apply(Preset p) {
        parametric = p.parametric;
        if (p.parametric) {
            bands.clear();
            for (SoundBand b : p.bands) if (bands.size() < MAX_BANDS) bands.add(b.copy());
            paramPreamp = p.preamp;
            paramName = p.name;
            paramEdited = false;
            autoEqId = "";
        } else {
            System.arraycopy(p.gains, 0, gains, 0, 10);
            graphicPreamp = p.preamp;
            graphicName = p.name;
            graphicEdited = false;
        }
        enabled = true;
    }

    /** The current mode's curve as a preset. */
    Preset toPreset(String presetName) {
        if (parametric) {
            ArrayList<SoundBand> b = new ArrayList<>();
            for (SoundBand x : bands) b.add(x.copy());
            return new Preset(presetName, paramPreamp, b);
        }
        return new Preset(presetName, graphicPreamp, gains.clone());
    }

    /** Built-in tone curves. The preamp is worked out from the real combined curve so none clips. */
    static List<Preset> builtIns(Context c) {
        ArrayList<Preset> out = new ArrayList<>();
        int[] names = { R.string.sound_preset_flat, R.string.sound_preset_bass, R.string.sound_preset_treble,
                R.string.sound_preset_vocal, R.string.sound_preset_loudness, R.string.sound_preset_classical,
                R.string.sound_preset_rock, R.string.sound_preset_electronic, R.string.sound_preset_speech };
        float[][] curves = {
            { 0, 0, 0, 0, 0, 0, 0, 0, 0, 0 },
            { 6, 5, 3.5f, 1.5f, 0, 0, 0, 0, 0, 0 },
            { 0, 0, 0, 0, 0, 0.5f, 1.5f, 3.5f, 5, 6 },
            { -2, -2, -1, 0.5f, 2, 3.5f, 3, 1, -0.5f, -1.5f },
            { 5, 4, 1.5f, 0, -1, -1, 0, 1, 3, 4.5f },
            { 3, 2, 1, 0, 0, 0, -1, 0, 1.5f, 3 },
            { 4, 3, 1, -1, -2, -1, 1, 2.5f, 3.5f, 4 },
            { 5, 4, 1.5f, 0, -1.5f, 0.5f, 0, 1, 3.5f, 4.5f },
            { -8, -6, -3, 0, 2, 3.5f, 3.5f, 2, 0, -3 },
        };
        for (int i = 0; i < names.length; i++) {
            ArrayList<SoundBand> list = new ArrayList<>();
            for (int k = 0; k < 10; k++) {
                if (curves[i][k] != 0) list.add(new SoundBand(SoundBand.PEAKING, FREQS[k], curves[i][k], GRAPHIC_Q));
            }
            float pre = -Math.round(peakDb(list) * 10f) / 10f;
            out.add(new Preset(c.getString(names[i]), pre == 0f ? 0f : pre, curves[i]));
        }
        return out;
    }

    static List<Preset> userPresets(Context c) {
        ArrayList<Preset> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(Prefs.get(c).getString(KEY_USER, "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o != null) out.add(Preset.fromJson(o));
            }
        } catch (JSONException ignored) { }
        return out;
    }

    static void saveUserPresets(Context c, List<Preset> list) {
        JSONArray a = new JSONArray();
        try {
            for (Preset p : list) a.put(p.toJson());
        } catch (JSONException ignored) { }
        Prefs.get(c).edit().putString(KEY_USER, a.toString()).apply();
    }

    /** Add or replace (same name, ignoring case). */
    static void putUserPreset(Context c, Preset p) {
        List<Preset> list = userPresets(c);
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).name.equalsIgnoreCase(p.name)) { list.set(i, p); saveUserPresets(c, list); return; }
        }
        list.add(p);
        saveUserPresets(c, list);
    }

    // ---- JSON helpers ----

    static JSONArray gainsJson(float[] g) throws JSONException {
        JSONArray a = new JSONArray();
        for (float v : g) a.put((double) v);
        return a;
    }

    static JSONArray bandsJson(List<SoundBand> list) throws JSONException {
        JSONArray a = new JSONArray();
        for (SoundBand b : list) {
            JSONObject o = new JSONObject();
            o.put("type", SoundBand.JSON_NAMES[b.type]);
            o.put("frequencyHz", (double) b.freq);
            o.put("gainDb", (double) b.gain);
            o.put("q", (double) b.q);
            o.put("enabled", b.on);
            a.put(o);
        }
        return a;
    }

    static void readGains(JSONObject o, float[] out) {
        JSONArray a = o.optJSONArray("graphicGainsDb");
        if (a == null) return;
        for (int i = 0; i < 10 && i < a.length(); i++) {
            float v = (float) a.optDouble(i, 0);
            out[i] = Float.isNaN(v) ? 0f : Math.max(-GRAPHIC_MAX, Math.min(GRAPHIC_MAX, v));
        }
    }

    static void readBands(JSONObject o, List<SoundBand> out) {
        JSONArray a = o.optJSONArray("parametricBands");
        if (a == null) return;
        for (int i = 0; i < a.length() && out.size() < MAX_BANDS; i++) {
            JSONObject b = a.optJSONObject(i);
            if (b == null) continue;
            SoundBand band = new SoundBand(SoundBand.typeFromJson(b.optString("type")),
                    (float) b.optDouble("frequencyHz", 1000), (float) b.optDouble("gainDb", 0), (float) b.optDouble("q", 1));
            band.on = b.optBoolean("enabled", true);
            out.add(band);
        }
    }
}
