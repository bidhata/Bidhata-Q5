package org.bidhata.player;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Song lyrics: either synced (LRC, one time per line) or plain text.
 * Plain Java on purpose, so the parser can be tried on a desktop.
 */
final class Lyrics {

    /** Where the text came from, shown small under the lyrics. */
    static final int FROM_FILE = 0, FROM_TAGS = 1, FROM_ONLINE = 2;

    final String[] lines;
    /** Start of each line in ms, sorted; null for plain lyrics. */
    final long[] times;
    int source;

    private Lyrics(String[] lines, long[] times) {
        this.lines = lines;
        this.times = times;
    }

    boolean synced() { return times != null; }

    /** Index of the line playing at ms, or -1 before the first one. */
    int lineAt(long ms) {
        if (times == null) return -1;
        int lo = 0, hi = times.length - 1, found = -1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            if (times[mid] <= ms) { found = mid; lo = mid + 1; } else hi = mid - 1;
        }
        return found;
    }

    // [mm:ss], [mm:ss.x], [mm:ss.xx], [mm:ss.xxx], also [mm:ss:xx] and [h:mm:ss.xx]
    private static final Pattern STAMP = Pattern.compile("\\[(\\d{1,3}):(\\d{1,2})(?::(\\d{1,2}))?(?:[.:,](\\d{1,3}))?\\]");
    private static final Pattern OFFSET = Pattern.compile("(?im)^\\s*\\[offset:\\s*([+-]?\\d+)\\s*\\]");
    // [ar:..], [ti:..], [length:..] and friends
    private static final Pattern TAG = Pattern.compile("^\\[[a-zA-Z#][^\\]]*\\]\\s*$");
    // word timings of "enhanced" LRC: <00:12.34>
    private static final Pattern WORD = Pattern.compile("<\\d{1,3}:\\d{1,2}(?:[.:]\\d{1,3})?>");

    /** Parses LRC or plain text; null when there is nothing to show. */
    static Lyrics parse(String text) {
        if (text == null) return null;
        text = text.replace("﻿", "").replace("\r\n", "\n").replace('\r', '\n');
        if (text.trim().isEmpty()) return null;

        long offset = 0;
        Matcher om = OFFSET.matcher(text);
        if (om.find()) {
            try { offset = Long.parseLong(om.group(1).replace("+", "")); } catch (NumberFormatException ignored) { }
        }

        final List<long[]> keys = new ArrayList<>();   // {time, order}
        final List<String> texts = new ArrayList<>();
        List<String> plain = new ArrayList<>();
        int stamped = 0;
        for (String raw : text.split("\n")) {
            String line = raw.trim();
            Matcher m = STAMP.matcher(line);
            int end = 0;
            List<Long> at = new ArrayList<>();
            while (m.find() && m.start() == end) {
                at.add(stampMs(m));
                end = m.end();
            }
            if (!at.isEmpty()) {
                stamped++;
                String words = WORD.matcher(line.substring(end)).replaceAll("").trim();
                for (long t : at) {
                    // a positive offset shows the lyrics earlier
                    keys.add(new long[] { Math.max(0, t - offset), keys.size() });
                    texts.add(words);
                }
            } else if (!TAG.matcher(line).matches()) {
                plain.add(raw.replaceAll("\\s+$", ""));
            }
        }

        if (stamped > 0 && stamped * 2 >= stamped + countNonEmpty(plain)) {
            Collections.sort(keys, new Comparator<long[]>() {
                @Override public int compare(long[] a, long[] b) {
                    return a[0] != b[0] ? Long.compare(a[0], b[0]) : Long.compare(a[1], b[1]);
                }
            });
            String[] lines = new String[keys.size()];
            long[] times = new long[keys.size()];
            for (int i = 0; i < lines.length; i++) {
                times[i] = keys.get(i)[0];
                lines[i] = texts.get((int) keys.get(i)[1]);
            }
            return new Lyrics(lines, times);
        }

        // plain text: drop leading/trailing blank lines, keep the stanza gaps
        int a = 0, b = plain.size();
        while (a < b && plain.get(a).trim().isEmpty()) a++;
        while (b > a && plain.get(b - 1).trim().isEmpty()) b--;
        if (a >= b) return null;
        return new Lyrics(plain.subList(a, b).toArray(new String[0]), null);
    }

    private static int countNonEmpty(List<String> l) {
        int n = 0;
        for (String s : l) if (!s.trim().isEmpty()) n++;
        return n;
    }

    private static long stampMs(Matcher m) {
        long a = Long.parseLong(m.group(1)), b = Long.parseLong(m.group(2));
        long min, sec;
        String frac;
        if (m.group(3) != null) {
            // either h:mm:ss or mm:ss:xx (an old variant with hundredths after a colon)
            if (m.group(4) != null) { min = a * 60 + b; sec = Long.parseLong(m.group(3)); frac = m.group(4); }
            else { min = a; sec = b; frac = m.group(3); }
        } else {
            min = a; sec = b; frac = m.group(4);
        }
        long ms = (min * 60 + sec) * 1000;
        if (frac != null) {
            int v = Integer.parseInt(frac);
            ms += frac.length() == 1 ? v * 100 : frac.length() == 2 ? v * 10 : v;
        }
        return ms;
    }

    /** Text of a .lrc file: BOM aware, UTF-8 by default, Windows-1252 if it is not valid UTF-8. */
    static String decode(byte[] b) {
        if (b.length >= 3 && (b[0] & 0xff) == 0xEF && (b[1] & 0xff) == 0xBB && (b[2] & 0xff) == 0xBF)
            return new String(b, 3, b.length - 3, Charset.forName("UTF-8"));
        if (b.length >= 2 && (b[0] & 0xff) == 0xFF && (b[1] & 0xff) == 0xFE)
            return new String(b, 2, b.length - 2, Charset.forName("UTF-16LE"));
        if (b.length >= 2 && (b[0] & 0xff) == 0xFE && (b[1] & 0xff) == 0xFF)
            return new String(b, 2, b.length - 2, Charset.forName("UTF-16BE"));
        try {
            return Charset.forName("UTF-8").newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(b)).toString();
        } catch (CharacterCodingException e) {
            return new String(b, Charset.forName("windows-1252"));
        }
    }

    /** Back to LRC text, for the download cache. */
    String toLrc() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < lines.length; i++) {
            if (times != null) {
                long t = times[i];
                sb.append(String.format(java.util.Locale.ROOT, "[%02d:%02d.%02d]", t / 60000, t / 1000 % 60, t % 1000 / 10));
            }
            sb.append(lines[i]).append('\n');
        }
        return sb.toString();
    }

    @Override public String toString() {
        return (times != null ? "synced " : "plain ") + Arrays.toString(lines);
    }
}
