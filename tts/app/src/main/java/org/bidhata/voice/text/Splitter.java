package org.bidhata.voice.text;

import java.util.ArrayList;
import java.util.List;

/**
 * Cuts text into pieces the voice renders one at a time. On the Q5 a voice needs 2–3 s of work
 * per second of speech, so the first piece is kept short (audio starts sooner) and the rest stay
 * under about {@link #MAX_CHUNK} characters, cut at clause marks where possible.
 * Plain Java (host-tested).
 */
public final class Splitter {
    private Splitter() { }

    /** Longest piece after the first, in characters. */
    public static final int MAX_CHUNK = 120;
    /**
     * Longest first piece of a request. First audio arrives after roughly RTF x its spoken length:
     * about 40 characters is 2–3 s of speech, so 5–8 s of waiting at RTF 1.9–2.8. Tune on the device.
     */
    public static final int FIRST_CHUNK = 40;
    /** A first clause shorter than this ("Well,") is joined to the next one. */
    private static final int MIN_CLAUSE = 12;

    private static boolean sentenceEnd(char c) {
        return c == '.' || c == '!' || c == '?' || c == '।' || c == '॥' || c == '…' || c == '\n';
    }

    private static boolean closer(char c) {
        return c == '"' || c == '\'' || c == ')' || c == ']' || c == '”' || c == '’' || c == '»';
    }

    private static boolean clauseMark(char c) {
        return c == ',' || c == ';' || c == ':' || c == '—' || c == '–' || c == '،' || c == '、';
    }

    /** Sentences, each with its end mark. Very short pieces ("J.") join the next sentence. */
    public static List<String> sentences(String text) {
        List<String> out = new ArrayList<String>();
        StringBuilder cur = new StringBuilder();
        int n = text.length();
        for (int i = 0; i < n; i++) {
            char c = text.charAt(i);
            cur.append(c);
            if (!sentenceEnd(c)) continue;
            // a dot inside a number or a word ("3.5", "a.m") does not end a sentence
            if (c == '.' && i + 1 < n && !Character.isWhitespace(text.charAt(i + 1)) && !closer(text.charAt(i + 1))) continue;
            while (i + 1 < n && (sentenceEnd(text.charAt(i + 1)) || closer(text.charAt(i + 1)))) cur.append(text.charAt(++i));
            String s = cur.toString().trim();
            if (letters(s) <= 2 && i + 1 < n) continue;   // initials, stray marks: keep going
            if (s.length() > 0) out.add(s);
            cur.setLength(0);
        }
        String s = cur.toString().trim();
        if (s.length() > 0) {
            if (letters(s) == 0 && !out.isEmpty()) out.set(out.size() - 1, out.get(out.size() - 1) + " " + s);
            else out.add(s);
        }
        return out;
    }

    private static int letters(String s) {
        int k = 0;
        for (int i = 0; i < s.length(); i++) if (Character.isLetterOrDigit(s.charAt(i))) k++;
        return k;
    }

    /** Clauses of one sentence, each with its trailing mark. */
    static List<String> clauses(String s) {
        List<String> out = new ArrayList<String>();
        int start = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (!clauseMark(c)) continue;
            // "1,000" is not a clause break
            if (c == ',' && i > 0 && i + 1 < s.length() && Character.isDigit(s.charAt(i - 1)) && Character.isDigit(s.charAt(i + 1))) continue;
            String part = s.substring(start, i + 1).trim();
            if (part.length() > 0) out.add(part);
            start = i + 1;
        }
        String tail = s.substring(start).trim();
        if (tail.length() > 0) out.add(tail);
        return out;
    }

    /** Pieces of at most max characters: whole clauses where they fit, else cut between words. */
    static List<String> pack(List<String> clauses, int max) {
        List<String> out = new ArrayList<String>();
        StringBuilder cur = new StringBuilder();
        for (String c : clauses) {
            if (c.length() > max) {
                if (cur.length() > 0) { out.add(cur.toString()); cur.setLength(0); }
                out.addAll(byWords(c, max));
                continue;
            }
            if (cur.length() > 0 && cur.length() + 1 + c.length() > max) { out.add(cur.toString()); cur.setLength(0); }
            if (cur.length() > 0) cur.append(' ');
            cur.append(c);
        }
        if (cur.length() > 0) out.add(cur.toString());
        return out;
    }

    static List<String> byWords(String s, int max) {
        List<String> out = new ArrayList<String>();
        while (s.length() > max) {
            int cut = s.lastIndexOf(' ', max);
            if (cut < max / 3) cut = s.indexOf(' ', max);   // one very long word: cut after it
            if (cut <= 0) break;
            out.add(s.substring(0, cut).trim());
            s = s.substring(cut + 1).trim();
        }
        if (s.length() > 0) out.add(s);
        return out;
    }

    /**
     * The pieces for one request (or one run of it). With {@code shortFirst} the first piece is
     * at most {@link #FIRST_CHUNK} characters: the first clause when it fits, else the first words.
     */
    public static List<String> chunks(String text, boolean shortFirst) {
        return chunks(text, shortFirst, MAX_CHUNK);
    }

    /** As above with another limit; a large one keeps whole sentences together. */
    public static List<String> chunks(String text, boolean shortFirst, int maxChunk) {
        List<String> out = new ArrayList<String>();
        boolean first = shortFirst;
        for (String sentence : sentences(text)) {
            List<String> cl = clauses(sentence);
            if (first) {
                first = false;
                if (sentence.length() > FIRST_CHUNK) {
                    String head = cl.get(0);
                    int used = 1;
                    while (head.length() < MIN_CLAUSE && used < cl.size()
                            && head.length() + 1 + cl.get(used).length() <= FIRST_CHUNK) {
                        head = head + " " + cl.get(used++);
                    }
                    List<String> rest = new ArrayList<String>(cl.subList(used, cl.size()));
                    if (head.length() > FIRST_CHUNK) {
                        List<String> words = byWords(head, FIRST_CHUNK);
                        head = words.get(0);
                        // the rest of that clause goes back in front as one piece
                        StringBuilder r = new StringBuilder();
                        for (int i = 1; i < words.size(); i++) { if (r.length() > 0) r.append(' '); r.append(words.get(i)); }
                        if (r.length() > 0) rest.add(0, r.toString());
                    }
                    out.add(head);
                    if (!rest.isEmpty()) out.addAll(pack(rest, maxChunk));
                    continue;
                }
            }
            if (sentence.length() <= maxChunk) out.add(sentence);
            else out.addAll(pack(cl, maxChunk));
        }
        return out;
    }
}
