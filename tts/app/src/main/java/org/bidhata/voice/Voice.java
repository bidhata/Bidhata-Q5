package org.bidhata.voice;

import org.bidhata.voice.text.Script;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.util.Locale;

/**
 * One installed voice pack: a folder with the model (.onnx), tokens.txt, espeak-ng-data/ and a
 * small voice.json (see tools/make-voices.sh for the fields).
 */
public final class Voice {
    public final String id;
    /** ISO 639-2: Script.BEN, HIN or ENG. */
    public final String lang;
    public final String name;
    public final int sampleRate;
    public final int numSpeakers;
    public final int defaultSpeaker;
    /** Speakers worth offering (for the Bengali voice: the Indian ones); may be empty. */
    public final int[] speakers;
    public final String licence;
    public final File dir, model, tokens, espeak;

    private Voice(File dir, JSONObject j, File model) {
        this.dir = dir;
        this.id = j.optString("id", dir.getName());
        this.lang = normLang(j.optString("language", "eng"));
        this.name = j.optString("name", id);
        this.sampleRate = j.optInt("sampleRate", 22050);
        this.numSpeakers = Math.max(1, j.optInt("numSpeakers", 1));
        this.defaultSpeaker = j.optInt("defaultSpeaker", 0);
        JSONArray sp = j.optJSONArray("speakers");
        int[] s = new int[sp == null ? 0 : sp.length()];
        for (int i = 0; i < s.length; i++) s[i] = sp.optInt(i);
        this.speakers = s;
        this.licence = j.optString("licence", "");
        this.model = model;
        this.tokens = new File(dir, "tokens.txt");
        this.espeak = new File(dir, "espeak-ng-data");
    }

    /** Reads a voice folder; null if it is not a complete voice. */
    static Voice load(File dir) {
        try {
            File json = new File(dir, "voice.json");
            JSONObject j = json.isFile() ? new JSONObject(read(json)) : new JSONObject();
            File model = new File(dir, j.optString("model", "model.onnx"));
            if (!model.isFile()) {
                File[] onnx = dir.listFiles();
                model = null;
                if (onnx != null) for (File f : onnx) if (f.getName().endsWith(".onnx")) { model = f; break; }
            }
            if (model == null || !new File(dir, "tokens.txt").isFile()) return null;
            return new Voice(dir, j, model);
        } catch (Exception e) {
            return null;
        }
    }

    public Locale locale() {
        if (Script.BEN.equals(lang)) return new Locale("bn", "IN");
        if (Script.HIN.equals(lang)) return new Locale("hi", "IN");
        return new Locale("en", "US");
    }

    /** ISO 3166 alpha-3 country, as the TTS framework asks for it. */
    public String country3() {
        return Script.ENG.equals(lang) ? "USA" : "IND";
    }

    public boolean hasSpeaker(int sid) { return sid >= 0 && sid < numSpeakers; }

    /** Bytes on storage (walks the folder; call off the main thread for big packs). */
    public long sizeBytes() { return size(dir); }

    private static long size(File f) {
        if (f.isFile()) return f.length();
        long n = 0;
        File[] k = f.listFiles();
        if (k != null) for (File c : k) n += size(c);
        return n;
    }

    /** "bn", "ben", "bn-IN", "bn_IN" … to Script's three-letter codes; null if not one of ours. */
    public static String normLang(String l) {
        if (l == null) return null;
        l = l.toLowerCase(Locale.US);
        int cut = l.indexOf('-') >= 0 ? l.indexOf('-') : l.indexOf('_');
        if (cut >= 0) l = l.substring(0, cut);
        if (l.equals("bn") || l.equals("ben")) return Script.BEN;
        if (l.equals("hi") || l.equals("hin")) return Script.HIN;
        if (l.equals("en") || l.equals("eng")) return Script.ENG;
        return null;
    }

    static String read(File f) throws java.io.IOException {
        FileInputStream in = new FileInputStream(f);
        try {
            byte[] b = new byte[(int) Math.min(f.length(), 1 << 20)];
            int n = 0, k;
            while (n < b.length && (k = in.read(b, n, b.length - n)) > 0) n += k;
            return new String(b, 0, n, "UTF-8");
        } finally {
            in.close();
        }
    }
}
