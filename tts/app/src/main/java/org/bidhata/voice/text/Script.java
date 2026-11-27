package org.bidhata.voice.text;

import java.util.ArrayList;
import java.util.List;

/**
 * Which language a piece of text is written in, judged by script only:
 * Bengali block, Devanagari block, everything else English. Plain Java (host-tested).
 */
public final class Script {
    public static final String BEN = "ben";
    public static final String HIN = "hin";
    public static final String ENG = "eng";

    private Script() { }

    /** A stretch of text in one script. */
    public static final class Run {
        public final String lang;
        public final String text;
        public final int letters;
        Run(String lang, String text, int letters) { this.lang = lang; this.text = text; this.letters = letters; }
        @Override public String toString() { return lang + ":" + text; }
    }

    /** The language of one character, or null for digits, punctuation, spaces and other neutrals. */
    public static String of(char c) {
        if (c >= 0x0980 && c <= 0x09FF) {
            return (c >= 0x09E6 && c <= 0x09EF) ? null : BEN;   // Bengali digits are neutral
        }
        if (c >= 0x0900 && c <= 0x097F) {
            // the dandas (। ॥) are shared by Bengali and Hindi, and Devanagari digits are neutral
            if (c == 0x0964 || c == 0x0965 || (c >= 0x0966 && c <= 0x096F)) return null;
            return HIN;
        }
        if (Character.isLetter(c)) return ENG;
        return null;
    }

    /** The script with the most letters; null if the text has no letters at all. */
    public static String dominant(CharSequence s) {
        int b = 0, h = 0, e = 0;
        for (int i = 0; i < s.length(); i++) {
            String l = of(s.charAt(i));
            if (l == BEN) b++;
            else if (l == HIN) h++;
            else if (l == ENG) e++;
        }
        if (b == 0 && h == 0 && e == 0) return null;
        if (b >= h && b >= e) return BEN;
        if (h >= e) return HIN;
        return ENG;
    }

    /** Number of letters of the given script. */
    public static int count(CharSequence s, String lang) {
        int n = 0;
        for (int i = 0; i < s.length(); i++) if (of(s.charAt(i)) == lang) n++;
        return n;
    }

    /**
     * Splits text into runs of one script. Neutral characters stay with the run they follow
     * (leading ones join the first run), and runs shorter than {@code minLetters} letters are
     * folded into their neighbour, so a stray Latin letter does not switch voices.
     */
    public static List<Run> runs(String s, int minLetters) {
        List<String> langs = new ArrayList<String>();
        List<StringBuilder> texts = new ArrayList<StringBuilder>();
        List<int[]> counts = new ArrayList<int[]>();
        StringBuilder pending = new StringBuilder();   // neutrals before the first letter
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            String l = of(c);
            if (l == null) {
                if (texts.isEmpty()) pending.append(c);
                else texts.get(texts.size() - 1).append(c);
                continue;
            }
            if (langs.isEmpty() || langs.get(langs.size() - 1) != l) {
                langs.add(l);
                StringBuilder sb = new StringBuilder();
                if (texts.isEmpty()) { sb.append(pending); pending.setLength(0); }
                texts.add(sb);
                counts.add(new int[1]);
            }
            texts.get(texts.size() - 1).append(c);
            counts.get(counts.size() - 1)[0]++;
        }
        List<Run> out = new ArrayList<Run>();
        if (texts.isEmpty()) {
            if (pending.length() > 0) out.add(new Run(null, pending.toString(), 0));
            return out;
        }
        // fold short runs into the previous one (or the next, for the first run)
        for (int i = 0; i < texts.size(); i++) {
            String l = langs.get(i);
            String t = texts.get(i).toString();
            int n = counts.get(i)[0];
            if (!out.isEmpty() && (n < minLetters || out.get(out.size() - 1).lang == l)) {
                Run prev = out.remove(out.size() - 1);
                out.add(new Run(prev.lang, prev.text + t, prev.letters + n));
            } else {
                out.add(new Run(l, t, n));
            }
        }
        if (out.size() > 1 && out.get(0).letters < minLetters) {
            Run a = out.remove(0), b = out.remove(0);
            out.add(0, new Run(b.lang, a.text + b.text, a.letters + b.letters));
        }
        return out;
    }

    /**
     * Runs for voices that read mixed text well (the online ones): every Bengali or Devanagari
     * letter goes to its own language, since an English voice cannot read those scripts, but in
     * mostly Indic text ({@code dom}) a Latin run shorter than {@code keepLatin} letters stays with
     * the nearest Indic run. Neutral text with no letters at all is given {@code dom}.
     */
    public static List<Run> voiceRuns(String text, String dom, int keepLatin) {
        List<Run> runs = runs(text, 1);
        String[] langs = new String[runs.size()];
        for (int i = 0; i < langs.length; i++) langs[i] = runs.get(i).lang == null ? dom : runs.get(i).lang;
        for (int i = 0; i < langs.length; i++) {
            if (ENG.equals(dom) || !ENG.equals(langs[i]) || runs.get(i).letters >= keepLatin) continue;
            String near = null;
            for (int k = i - 1; k >= 0 && near == null; k--) if (!ENG.equals(langs[k])) near = langs[k];
            for (int k = i + 1; k < langs.length && near == null; k++) if (!ENG.equals(langs[k])) near = langs[k];
            if (near != null) langs[i] = near;
        }
        List<Run> out = new ArrayList<Run>();
        for (int i = 0; i < langs.length; i++) {
            Run r = runs.get(i);
            Run last = out.isEmpty() ? null : out.get(out.size() - 1);
            if (last != null && last.lang.equals(langs[i])) out.set(out.size() - 1, new Run(last.lang, last.text + r.text, last.letters + r.letters));
            else out.add(new Run(langs[i], r.text, r.letters));
        }
        return out;
    }
}
