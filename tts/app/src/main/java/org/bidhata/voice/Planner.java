package org.bidhata.voice;

import android.content.Context;

import org.bidhata.voice.text.Script;
import org.bidhata.voice.text.Splitter;
import org.bidhata.voice.text.TextNorm;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Decides which voice says which part of a request, and cuts it into pieces.
 *
 * The language comes from the script, not from what the reading app claims (Cool Reader often
 * says en_US for a Bengali book). Mixed text:
 *  - If the text has exactly two languages with installed voices, and both models are loaded
 *    already (or one is and the other fits beside it, Engine.canHoldSecond: rarely true with
 *    1 GB), each run of at least a few words gets its own voice.
 *  - Otherwise the whole request goes to the voice of the dominant script. Loading the other
 *    model would mean 13–16 s of silence, twice, and pushing the first one out of memory.
 *  - A short Latin passage while a Bengali or Hindi voice is in use stays with that voice:
 *    espeak-ng reads Latin words inside Indic text passably, and it saves two model swaps.
 *    (The reverse is not done: an English voice cannot read Bengali or Devanagari script.)
 */
final class Planner {
    private Planner() { }

    static final class Piece {
        /** The on-device voice; null for an online piece (its fallback is found when needed). */
        final Voice voice;
        final int sid;
        final String text;
        /** Online pieces: the Edge voice name and the piece's language. */
        final String cloud, lang;
        Piece(Voice v, int sid, String text) { this(v, sid, text, null, v.lang); }
        Piece(Voice v, int sid, String text, String cloud, String lang) {
            this.voice = v; this.sid = sid; this.text = text; this.cloud = cloud; this.lang = lang;
        }
    }

    /** A run of another script needs this many letters (two or three words) to get its own voice. */
    private static final int MIN_RUN_LETTERS = 12;
    /** Sentences longer than this are still cut (at clauses), even with splitting off. */
    private static final int WHOLE_SENTENCE = 400;
    /** Latin letters below this many stay with a loaded Indic voice (see above). */
    private static final int KEEP_INDIC_FOR_LATIN = 120;

    /**
     * @param lang     language the caller asked for (ISO 639-2/1), only used when the text has no letters
     * @param prefer   a voice the caller picked (voice API or a Settings sample), used for its own language
     * @param sid      speaker for {@code prefer}, or -1 for the saved one
     */
    static List<Piece> plan(Context c, String raw, String lang, Voice prefer, int sid) {
        List<Piece> out = new ArrayList<Piece>();
        String text = TextNorm.clean(raw);
        if (text.length() == 0) return out;
        Engine e = Engine.get(c);

        String dom = Script.dominant(text);
        if (dom == null) dom = fallbackLang(c, lang, prefer);
        Voice main = pick(c, dom, prefer);
        if (main == null) main = pick(c, fallbackLang(c, lang, prefer), prefer);
        if (main == null) main = e.current();
        if (main == null && !VoiceStore.all().isEmpty()) main = VoiceStore.all().get(0);
        if (main == null) return out;

        Voice cur = e.current();
        if (Script.ENG.equals(dom) && cur != null && !Script.ENG.equals(cur.lang) && !e.isLoaded(main.id)
                && Script.count(text, Script.ENG) < KEEP_INDIC_FOR_LATIN && e.usedWithin(60000)) {
            main = cur;
        }

        List<Script.Run> runs = Script.runs(text, MIN_RUN_LETTERS);
        boolean multi = runs.size() > 1;
        if (multi) {
            // every voice needed must be loaded already, or the main one loaded and the other
            // fitting beside it; anything else means a 13–16 s load in the middle of reading
            java.util.LinkedHashSet<Voice> need = new java.util.LinkedHashSet<Voice>();
            need.add(main);
            for (Script.Run r : runs) {
                if (r.lang == null || r.lang.equals(main.lang)) continue;
                Voice v = pick(c, r.lang, prefer);
                if (v == null) { multi = false; break; }
                need.add(v);
            }
            if (multi) multi = need.size() == 2 && bothFit(e, need);
        }
        boolean first = true;
        if (!multi) {
            add(c, out, main, prefer, sid, text, true);
            return out;
        }
        for (Script.Run r : runs) {
            Voice v = r.lang == null || r.lang.equals(main.lang) ? main : pick(c, r.lang, prefer);
            add(c, out, v, prefer, sid, r.text, first);
            first = false;
        }
        return out;
    }

    // --- online --------------------------------------------------------------------------------

    /** Latin runs shorter than this stay with a Bengali or Hindi online voice (they read English words well). */
    private static final int ONLINE_KEEP_LATIN = 40;

    /**
     * Pieces for the online voices: whole sentences (the neural voices need the sentence for
     * their intonation, and they are fast), each in the voice of its script. Numbers and
     * abbreviations are left as written: the service reads them better than our expansion.
     * Needs no voice pack and never touches the on-device models.
     *
     * @param force an online voice for its own language (Settings samples), or null
     */
    static List<Piece> planOnline(Context c, String raw, String lang, String force) {
        List<Piece> out = new ArrayList<Piece>();
        String text = TextNorm.clean(raw);
        if (text.length() == 0) return out;
        String dom = Script.dominant(text);
        if (dom == null) dom = fallbackLang(c, lang, null);
        for (Script.Run seg : Script.voiceRuns(text, dom, ONLINE_KEEP_LATIN)) {
            String voice = force != null && seg.lang.equals(CloudVoices.langOf(force)) ? force : Prefs.onlineVoice(c, seg.lang);
            for (String s : Splitter.chunks(seg.text, false, WHOLE_SENTENCE)) {
                if (!sayable(s)) continue;
                out.add(new Piece(null, 0, s, voice, seg.lang));
            }
        }
        return out;
    }

    /** False for pieces of only punctuation and spaces, which have nothing to say. */
    private static boolean sayable(String s) {
        for (int i = 0; i < s.length(); i++) if (Character.isLetterOrDigit(s.charAt(i))) return true;
        return false;
    }

    /**
     * The on-device pieces for one online piece that could not be spoken online: its language's
     * installed voice (or any), cut as the offline settings say. Empty if no voice is installed.
     */
    static List<Piece> offlineFor(Context c, Piece p) {
        List<Piece> out = new ArrayList<Piece>();
        Voice v = VoiceStore.forLang(c, p.lang);
        if (v == null && !VoiceStore.all().isEmpty()) v = VoiceStore.all().get(0);
        if (v == null) return out;
        add(c, out, v, null, -1, p.text, true);
        return out;
    }

    private static boolean bothFit(Engine e, java.util.Set<Voice> need) {
        java.util.Iterator<Voice> it = need.iterator();
        Voice a = it.next(), b = it.next();
        boolean la = e.isLoaded(a.id), lb = e.isLoaded(b.id);
        if (la && lb) return true;
        if (la) return e.canHoldSecond(b);
        if (lb) return e.canHoldSecond(a);
        return false;
    }

    private static void add(Context c, List<Piece> out, Voice v, Voice prefer, int sid, String text, boolean shortFirst) {
        int s = (prefer != null && v.id.equals(prefer.id) && v.hasSpeaker(sid)) ? sid : Prefs.speaker(c, v);
        String norm = TextNorm.normalize(text, v.lang);
        List<String> chunks = Prefs.splitClauses(c) ? Splitter.chunks(norm, shortFirst)
                : Splitter.chunks(norm, false, WHOLE_SENTENCE);
        for (String chunk : chunks) out.add(new Piece(v, s, chunk));
    }

    private static Voice pick(Context c, String lang, Voice prefer) {
        if (lang == null) return null;
        if (prefer != null && prefer.lang.equals(lang)) return prefer;
        return VoiceStore.forLang(c, lang);
    }

    private static String fallbackLang(Context c, String lang, Voice prefer) {
        String l = Voice.normLang(lang);
        if (l != null) return l;
        if (prefer != null) return prefer.lang;
        l = Prefs.defaultLang(c);
        if (l != null) return l;
        l = Voice.normLang(Locale.getDefault().getLanguage());
        return l != null ? l : Script.ENG;
    }
}
