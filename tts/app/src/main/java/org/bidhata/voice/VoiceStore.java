package org.bidhata.voice;

import android.content.Context;
import android.os.Environment;
import android.os.SystemClock;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** The voice packs in /sdcard/Bidhata/Voices. A scan only reads a few small files. */
public final class VoiceStore {
    private VoiceStore() { }

    private static volatile List<Voice> sVoices = Collections.emptyList();
    private static volatile long sScanned;

    public static File root() {
        return new File(Environment.getExternalStorageDirectory(), "Bidhata/Voices");
    }

    public static synchronized List<Voice> scan() {
        List<Voice> out = new ArrayList<Voice>();
        File[] dirs = root().listFiles();
        if (dirs != null) {
            Arrays.sort(dirs);
            for (File d : dirs) {
                if (!d.isDirectory()) continue;
                Voice v = Voice.load(d);
                if (v != null) out.add(v);
            }
        }
        sVoices = Collections.unmodifiableList(out);
        sScanned = SystemClock.elapsedRealtime();
        return sVoices;
    }

    /** The installed voices; rescans when the last look is older than 30 s (cards come and go). */
    public static List<Voice> all() {
        if (SystemClock.elapsedRealtime() - sScanned > 30000) scan();
        return sVoices;
    }

    public static Voice byId(String id) {
        if (id == null) return null;
        for (Voice v : all()) if (v.id.equals(id)) return v;
        return null;
    }

    /** The voice for a language: the one picked in Settings, else the first installed. */
    public static Voice forLang(Context c, String lang) {
        if (lang == null) return null;
        Voice chosen = byId(Prefs.voiceFor(c, lang));
        if (chosen != null && chosen.lang.equals(lang)) return chosen;
        for (Voice v : all()) if (v.lang.equals(lang)) return v;
        return null;
    }

    public static List<Voice> ofLang(String lang) {
        List<Voice> out = new ArrayList<Voice>();
        for (Voice v : all()) if (v.lang.equals(lang)) out.add(v);
        return out;
    }

    /** Deletes a voice folder (Settings). */
    public static boolean delete(Voice v) {
        boolean ok = rm(v.dir);
        scan();
        return ok;
    }

    private static boolean rm(File f) {
        File[] k = f.listFiles();
        if (k != null) for (File c : k) rm(c);
        return f.delete();
    }
}
