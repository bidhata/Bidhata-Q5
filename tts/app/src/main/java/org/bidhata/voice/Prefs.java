package org.bidhata.voice;

import android.content.Context;
import android.content.SharedPreferences;

/** App settings (app-private). */
public final class Prefs {
    private Prefs() { }

    public static SharedPreferences get(Context c) {
        return c.getApplicationContext().getSharedPreferences("voice", Context.MODE_PRIVATE);
    }

    /** Language used when a text has no letters to judge by: "ben", "hin" or "eng"; null = system. */
    public static String defaultLang(Context c) { return get(c).getString("lang.default", null); }
    public static void setDefaultLang(Context c, String l) { get(c).edit().putString("lang.default", l).apply(); }

    public static String voiceFor(Context c, String lang) { return get(c).getString("voice." + lang, null); }
    public static void setVoiceFor(Context c, String lang, String id) { get(c).edit().putString("voice." + lang, id).apply(); }

    /** The chosen speaker of a multi-speaker voice; the voice's default if never chosen. */
    public static int speaker(Context c, Voice v) {
        int sid = get(c).getInt("sid." + v.id, v.defaultSpeaker);
        return v.hasSpeaker(sid) ? sid : 0;
    }
    public static void setSpeaker(Context c, Voice v, int sid) { get(c).edit().putInt("sid." + v.id, sid).apply(); }

    /** Our own speed factor in percent, on top of the rate the reading app asks for. */
    public static int rate(Context c) { return get(c).getInt("rate", 100); }
    public static void setRate(Context c, int r) { get(c).edit().putInt("rate", r).apply(); }

    /**
     * Split sentences at commas so speech starts sooner. With the voices 2–3x slower than real
     * time this trades one long pause before a sentence for a shorter one plus small pauses
     * inside it (less silence overall). Off: whole sentences, pauses only between them.
     */
    public static boolean splitClauses(Context c) { return get(c).getBoolean("split", true); }
    public static void setSplitClauses(Context c, boolean on) { get(c).edit().putBoolean("split", on).apply(); }

    /** Online voices while connected (the text is sent to Microsoft). On unless switched off. */
    public static boolean online(Context c) { return get(c).getBoolean("online", true); }
    public static void setOnline(Context c, boolean on) { get(c).edit().putBoolean("online", on).apply(); }

    /** The online voice for "ben", "hin" or "eng". */
    public static String onlineVoice(Context c, String lang) {
        String v = get(c).getString("online." + lang, null);
        return lang.equals(CloudVoices.langOf(v)) ? v : CloudVoices.of(lang)[0];
    }
    public static void setOnlineVoice(Context c, String lang, String name) { get(c).edit().putString("online." + lang, name).apply(); }

    public static String lastVoice(Context c) { return get(c).getString("last_voice", null); }
    public static void setLastVoice(Context c, String id) { get(c).edit().putString("last_voice", id).apply(); }
}
