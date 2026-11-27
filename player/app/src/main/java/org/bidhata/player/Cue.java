package org.bidhata.player;

import android.content.Context;
import android.database.Cursor;
import android.provider.MediaStore;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * CUE sheets: one long file (a whole CD rip) split into songs. Each CUE track becomes a Track
 * with a negative id; the part of the file it covers is kept here (range()), and the playback
 * service plays it with Engine.playRange / queueNextRange, so neighbouring tracks join gaplessly.
 *
 * For the library: albums() / albumsIn(folder) / tracksFor(folder), all off the main thread.
 */
final class Cue {
    private Cue() { }

    /** The part of a file one CUE track covers. end < 0: to the end of the file. */
    static final class Range {
        final String cuePath;
        final int number;
        final double startSec, endSec;
        Range(String cuePath, int number, double startSec, double endSec) {
            this.cuePath = cuePath; this.number = number; this.startSec = startSec; this.endSec = endSec;
        }
    }

    /** One CUE sheet (one album). */
    static final class Album {
        final String cuePath;
        final String title, performer, date, genre;
        /** the audio file(s) the sheet splits; the library can hide them as songs of their own */
        final List<String> audioPaths = new ArrayList<>();
        final List<Track> tracks = new ArrayList<>();
        Album(String cuePath, String title, String performer, String date, String genre) {
            this.cuePath = cuePath; this.title = title; this.performer = performer; this.date = date; this.genre = genre;
        }
    }

    private static final Map<Long, Range> ranges = new ConcurrentHashMap<>();
    private static final Map<String, Album> parsed = new ConcurrentHashMap<>();
    private static final Map<String, Long> parsedAt = new ConcurrentHashMap<>();

    /** The range of a CUE track, or null for an ordinary song. Any thread. */
    static Range range(Track t) { return t.id < 0 ? ranges.get(t.id) : null; }

    static boolean isCue(String path) { return path.toLowerCase(Locale.ROOT).endsWith(".cue"); }

    /** Used when the saved queue is read back: the track keeps its id, the range comes along. */
    static void register(long trackId, Range r) { ranges.put(trackId, r); }

    /** Every .cue file the media database has seen (it lists all files, not only music). */
    static List<String> findAll(Context c) {
        List<String> out = new ArrayList<>();
        Cursor cur = null;
        try {
            cur = c.getContentResolver().query(MediaStore.Files.getContentUri("external"),
                    new String[] {MediaStore.Files.FileColumns.DATA},
                    MediaStore.Files.FileColumns.DATA + " LIKE '%.cue'", null, null);
            while (cur != null && cur.moveToNext()) {
                String p = cur.getString(0);
                if (p != null && new File(p).isFile()) out.add(p);
            }
        } catch (RuntimeException ignored) {
            // no files table on this build: nothing found
        } finally {
            if (cur != null) cur.close();
        }
        Collections.sort(out);
        return out;
    }

    /** All CUE albums on the device. Background thread. */
    static List<Album> albums(Context c) { return albums(c, Tracks.byPath(Library.songs())); }

    /** Same, matching sheets against a library that is still being built. */
    static List<Album> albums(Context c, Map<String, Track> known) {
        List<Album> out = new ArrayList<>();
        for (String p : findAll(c)) {
            Album a = parse(p, known);
            if (a != null) out.add(a);
        }
        return out;
    }

    /** The CUE albums in one folder. Background thread. */
    static List<Album> albumsIn(String folder) {
        List<Album> out = new ArrayList<>();
        File[] files = new File(folder).listFiles();
        if (files == null) return out;
        Map<String, Track> known = Tracks.byPath(Library.songs());
        List<File> cues = new ArrayList<>();
        for (File f : files) if (f.isFile() && isCue(f.getName())) cues.add(f);
        Collections.sort(cues);
        for (File f : cues) {
            Album a = parse(f.getPath(), known);
            if (a != null) out.add(a);
        }
        return out;
    }

    /** Every CUE track in a folder, as songs. Background thread. */
    static List<Track> tracksFor(String folder) {
        List<Track> out = new ArrayList<>();
        for (Album a : albumsIn(folder)) out.addAll(a.tracks);
        return out;
    }

    /** One sheet (cached until the file changes), or null if unreadable or empty. Background thread. */
    static Album parse(String cuePath, Map<String, Track> known) {
        File f = new File(cuePath);
        long mod = f.lastModified();
        Long at = parsedAt.get(cuePath);
        if (at != null && at == mod) return parsed.get(cuePath);
        Album a;
        try {
            a = parseText(cuePath, read(f), known);
        } catch (IOException e) {
            a = null;
        }
        if (a == null || a.tracks.isEmpty()) {
            parsed.remove(cuePath);
            parsedAt.remove(cuePath);
            return null;
        }
        parsed.put(cuePath, a);
        parsedAt.put(cuePath, mod);
        return a;
    }

    /** UTF-8 when it is valid UTF-8, otherwise the Windows code page most rippers used. */
    static String read(File f) throws IOException {
        byte[] b;
        InputStream in = new FileInputStream(f);
        try {
            long n = f.length();
            if (n > 1 << 20) throw new IOException("not a cue sheet");
            b = new byte[(int) n];
            int off = 0;
            while (off < b.length) {
                int r = in.read(b, off, b.length - off);
                if (r < 0) break;
                off += r;
            }
        } finally {
            in.close();
        }
        return decode(b);
    }

    static String decode(byte[] b) {
        int skip = b.length >= 3 && (b[0] & 0xff) == 0xEF && (b[1] & 0xff) == 0xBB && (b[2] & 0xff) == 0xBF ? 3 : 0;
        try {
            return Charset.forName("UTF-8").newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(b, skip, b.length - skip)).toString();
        } catch (CharacterCodingException e) {
            return new String(b, skip, b.length - skip, Charset.forName("windows-1252"));
        }
    }

    // ---- parsing ----

    private static final class RawTrack {
        int number;
        String title, performer;
        double start = -1;
        int file;
    }

    private static Album parseText(String cuePath, String text, Map<String, Track> known) {
        File cue = new File(cuePath);
        String folder = cue.getParent();
        String title = null, performer = null, date = null, genre = null;
        List<String> files = new ArrayList<>();
        List<RawTrack> raw = new ArrayList<>();
        RawTrack cur = null;
        for (String line : text.split("\r\n|\r|\n")) {
            line = line.trim();
            if (line.isEmpty()) continue;
            String word = firstWord(line).toUpperCase(Locale.ROOT);
            String rest = line.length() > word.length() ? line.substring(word.length()).trim() : "";
            if ("FILE".equals(word)) {
                String name = fileName(rest);
                files.add(name);
                cur = null;
            } else if ("TRACK".equals(word)) {
                if (files.isEmpty()) continue;
                cur = new RawTrack();
                cur.number = parseInt(firstWord(rest));
                cur.file = files.size() - 1;
                // data tracks on mixed-mode CDs have no audio to play
                if (rest.toUpperCase(Locale.ROOT).contains("AUDIO")) raw.add(cur);
            } else if ("TITLE".equals(word)) {
                if (cur != null) cur.title = unquote(rest); else title = unquote(rest);
            } else if ("PERFORMER".equals(word)) {
                if (cur != null) cur.performer = unquote(rest); else performer = unquote(rest);
            } else if ("INDEX".equals(word) && cur != null) {
                String[] p = rest.split("\\s+");
                if (p.length >= 2 && parseInt(p[0]) == 1) cur.start = time(p[1]);
            } else if ("REM".equals(word) && cur == null) {
                String key = firstWord(rest).toUpperCase(Locale.ROOT);
                String val = unquote(rest.substring(Math.min(rest.length(), key.length())).trim());
                if ("DATE".equals(key)) date = val;
                else if ("GENRE".equals(key)) genre = val;
            }
        }
        String base = cue.getName();
        base = base.substring(0, base.length() - 4);
        Album album = new Album(cuePath, title != null && !title.isEmpty() ? title : base,
                performer != null ? performer : "", date, genre);
        List<String> audio = new ArrayList<>();
        for (String name : files) audio.add(resolve(folder, name, base, files.size()));
        for (String p : audio) if (p != null && !album.audioPaths.contains(p)) album.audioPaths.add(p);
        // the engine can't play part of a WavPack or DSD file: leave such an image as one song
        for (String p : album.audioPaths) if (!rangeable(p)) return null;

        for (int i = 0; i < raw.size(); i++) {
            RawTrack r = raw.get(i);
            String path = audio.get(r.file);
            if (r.start < 0 || path == null) continue;
            RawTrack nx = i + 1 < raw.size() ? raw.get(i + 1) : null;
            // the next track's start ends this one, if it lives in the same file
            double end = nx != null && nx.file == r.file && nx.start > r.start ? nx.start : -1;
            Track file = known != null ? known.get(path) : null;
            long durationMs;
            if (end > 0) durationMs = (long) ((end - r.start) * 1000);
            else {
                long fileMs = file != null ? file.durationMs : fileDurationMs(path);
                durationMs = Math.max(0, fileMs - (long) (r.start * 1000));
            }
            long id = Tracks.syntheticId(cuePath + "#" + i);
            String artist = r.performer != null && !r.performer.isEmpty() ? r.performer : album.performer;
            Track t = Tracks.make(id, path, r.title != null && !r.title.isEmpty() ? r.title : "Track " + r.number,
                    artist, album.title, coverId(cuePath), durationMs);
            ranges.put(id, new Range(cuePath, r.number, r.start, end));
            album.tracks.add(t);
        }
        return album;
    }

    /** One cover identity per sheet (bit 35; Library uses 33 for albums, 34 for scanned files). */
    static long coverId(String cuePath) { return (cuePath.hashCode() & 0xffffffffL) | (1L << 35); }

    private static boolean rangeable(String path) {
        String p = path.toLowerCase(Locale.ROOT);
        return !(p.endsWith(".wv") || p.endsWith(".dsf") || p.endsWith(".dff"));
    }

    /** The year from "REM DATE 1973" or "1973-05-01"; 0 if none. */
    static int year(String date) {
        if (date == null) return 0;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d{4})").matcher(date);
        return m.find() ? Integer.parseInt(m.group(1)) : 0;
    }

    /** mm:ss:ff, 75 frames a second */
    static double time(String s) {
        String[] p = s.split(":");
        if (p.length != 3) return -1;
        int m = parseInt(p[0]), sec = parseInt(p[1]), fr = parseInt(p[2]);
        if (m < 0 || sec < 0 || fr < 0) return -1;
        return m * 60 + sec + fr / 75.0;
    }

    /**
     * The FILE line names the file as it was when ripped; files are often re-encoded later
     * (CDImage.wav next to CDImage.flac). Try the name, then any case, then the same name with
     * another audio extension, then the sheet's own name, then the only audio file in the folder.
     */
    private static String resolve(String folder, String name, String cueBase, int fileCount) {
        name = name.replace('\\', '/');
        File direct = new File(folder, name);
        if (direct.isFile()) return direct.getPath();
        String leaf = name.substring(name.lastIndexOf('/') + 1);
        File[] all = new File(folder).listFiles();
        if (all == null) return null;
        String stem = stem(leaf).toLowerCase(Locale.ROOT);
        String cueStem = cueBase.toLowerCase(Locale.ROOT);
        File sameStem = null, cueNamed = null, only = null;
        int audioFiles = 0;
        for (File f : all) {
            if (!f.isFile()) continue;
            String n = f.getName();
            if (n.equalsIgnoreCase(leaf)) return f.getPath();
            if (!Tracks.isAudio(n)) continue;
            audioFiles++;
            only = f;
            String s = stem(n).toLowerCase(Locale.ROOT);
            if (s.equals(stem)) sameStem = f;
            if (s.equals(cueStem)) cueNamed = f;
        }
        if (sameStem != null) return sameStem.getPath();
        if (fileCount == 1 && cueNamed != null) return cueNamed.getPath();
        if (fileCount == 1 && audioFiles == 1) return only.getPath();
        return null;
    }

    private static long fileDurationMs(String path) {
        Track t = Tracks.forFile(path, null);
        return t != null ? t.durationMs : 0;
    }

    private static String stem(String n) {
        int dot = n.lastIndexOf('.');
        return dot > 0 ? n.substring(0, dot) : n;
    }

    private static String firstWord(String s) {
        int sp = 0;
        while (sp < s.length() && !Character.isWhitespace(s.charAt(sp))) sp++;
        return s.substring(0, sp);
    }

    /** FILE "name with spaces.flac" WAVE, or FILE name.flac WAVE */
    private static String fileName(String rest) {
        if (rest.startsWith("\"")) {
            int end = rest.indexOf('"', 1);
            return end > 0 ? rest.substring(1, end) : rest.substring(1);
        }
        int sp = rest.lastIndexOf(' ');
        return sp > 0 ? rest.substring(0, sp).trim() : rest;
    }

    private static String unquote(String s) {
        s = s.trim();
        if (s.length() >= 2 && s.startsWith("\"") && s.endsWith("\"")) return s.substring(1, s.length() - 1);
        if (s.startsWith("\"")) return s.substring(1);
        return s;
    }

    private static int parseInt(String s) {
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** For the playlist reader: track n of a sheet (1-based CUE number), or null. */
    static Track track(String cuePath, int number, Map<String, Track> known) {
        Album a = parse(cuePath, known);
        if (a == null) return null;
        for (Track t : a.tracks) {
            Range r = ranges.get(t.id);
            if (r != null && r.number == number) return t;
        }
        return null;
    }
}
