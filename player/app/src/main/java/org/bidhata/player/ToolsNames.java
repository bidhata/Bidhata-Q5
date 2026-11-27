package org.bidhata.player;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Guesses artist, title and track number from a file name. Made for untagged downloads such as
 * "Artist - Title (Official Video) [dQw4w9WgXcQ].mp3", "03. Artist - Title.flac" or "Title.m4a".
 */
final class ToolsNames {
    private ToolsNames() { }

    static final class Guess {
        String artist = "", title = "";
        int track;
    }

    // a YouTube id (11 chars) or any other bracketed id at the end: " [abc]" / " (abc123xyz_-)"
    private static final Pattern ID = Pattern.compile("\\s*[\\[(][A-Za-z0-9_-]{11}[\\])]\\s*$");
    // promo noise video sites add to titles
    private static final Pattern NOISE = Pattern.compile(
            "\\s*[\\[(](official\\s*)?(music\\s*|lyrics?\\s*|lyric\\s*|audio\\s*|hd\\s*|hq\\s*|4k\\s*|video\\s*|visuali[sz]er\\s*|explicit\\s*|clip\\s*)+[\\])]",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern NOISE2 = Pattern.compile(
            "\\s*[\\[(](official\\s+(music\\s+)?video|official\\s+audio|official\\s+lyric\\s+video|full\\s+audio|audio\\s+only)[^\\])]*[\\])]",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern LEADING_NO = Pattern.compile("^\\s*(\\d{1,3})\\s*([.\\-_)]|\\s)\\s*(.+)$");
    private static final Pattern DASH = Pattern.compile("\\s+[-–—~|]\\s+");

    static Guess fromPath(String path) {
        String name = path.substring(path.lastIndexOf('/') + 1);
        int dot = name.lastIndexOf('.');
        if (dot > 0) name = name.substring(0, dot);
        return fromName(name);
    }

    static Guess fromName(String name) {
        Guess g = new Guess();
        String s = name;
        if (!s.contains(" ") && s.contains("_")) s = s.replace('_', ' ');
        Matcher id = ID.matcher(s);
        if (id.find() && looksLikeId(s.substring(id.start()))) s = s.substring(0, id.start());
        s = NOISE2.matcher(s).replaceAll("");
        s = NOISE.matcher(s).replaceAll("");
        s = s.replaceAll("\\s{2,}", " ").trim();

        Matcher no = LEADING_NO.matcher(s);
        // "01 - Song", "3. Song" and "07 Song" are track numbers; "1999 - Song" and "2 Unlimited" are not
        if (no.matches() && no.group(1).length() <= 2 && !no.group(3).isEmpty()
                && (!no.group(2).trim().isEmpty() || no.group(1).length() == 2)) {
            g.track = Integer.parseInt(no.group(1));
            s = no.group(3).trim();
            if (s.startsWith("- ")) s = s.substring(2).trim();
        }

        Matcher d = DASH.matcher(s);
        if (d.find()) {
            g.artist = clean(s.substring(0, d.start()));
            g.title = clean(s.substring(d.end()));
        } else {
            g.title = clean(s);
        }
        if (g.title.isEmpty()) {
            g.title = g.artist;
            g.artist = "";
        }
        return g;
    }

    private static String clean(String s) {
        s = s.trim();
        // strip wrapping quotes: Artist - "Title"
        if (s.length() > 1 && (s.startsWith("\"") && s.endsWith("\"") || s.startsWith("'") && s.endsWith("'"))) {
            s = s.substring(1, s.length() - 1).trim();
        }
        return s;
    }

    /** First number in "3", "3/12", "03 of 12"; 0 when none. */
    static int number(String s) {
        Matcher m = Pattern.compile("\\d+").matcher(s == null ? "" : s);
        if (!m.find()) return 0;
        try { return Integer.parseInt(m.group()); } catch (NumberFormatException e) { return 0; }
    }

    /** A video id mixes case or has digits, '-' or '_'; a plain word such as "(Orchestral)" does not. */
    private static boolean looksLikeId(String bracketed) {
        String t = bracketed.trim();
        t = t.substring(1, t.length() - 1);
        boolean digit = false, upperInside = false;
        for (int i = 0; i < t.length(); i++) {
            char ch = t.charAt(i);
            if (Character.isDigit(ch) || ch == '-' || ch == '_') digit = true;
            if (i > 0 && Character.isUpperCase(ch)) upperInside = true;
        }
        return digit || upperInside;
    }
}
