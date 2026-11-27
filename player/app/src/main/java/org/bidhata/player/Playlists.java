package org.bidhata.player;

import android.content.Context;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Environment;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.net.URLDecoder;
import java.nio.charset.Charset;
import java.text.Collator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Playlists are plain M3U8 files in /sdcard/Playlists, so they can be copied to and from a
 * computer over USB and other players read them. Paths next to the folder are written relative
 * ("../Music/x.flac"), others absolute. Reading accepts .m3u and .m3u8, relative or absolute,
 * Windows separators, file:// URLs, UTF-8 or the Windows code page. Unreadable entries are kept
 * as they were when the playlist is saved again.
 *
 * A CUE track is written as "#BIDHATA-CUE:<n>" followed by the .cue file; other players see
 * the whole sheet, this one the single track.
 */
final class Playlists {
    private Playlists() { }

    private static final Charset UTF8 = Charset.forName("UTF-8");
    private static final String CUE_TAG = "#BIDHATA-CUE:";

    /** One line of a playlist: the song, or (if it cannot be found) the text as written. */
    static final class Entry {
        final String line;
        final int cueNumber;
        final Track track;
        Entry(String line, int cueNumber, Track track) { this.line = line; this.cueNumber = cueNumber; this.track = track; }
    }

    static File dir() { return new File(Environment.getExternalStorageDirectory(), "Playlists"); }

    static String name(File f) {
        String n = f.getName();
        int dot = n.lastIndexOf('.');
        return dot > 0 ? n.substring(0, dot) : n;
    }

    static boolean isPlaylist(String name) {
        String n = name.toLowerCase(Locale.ROOT);
        return n.endsWith(".m3u8") || n.endsWith(".m3u");
    }

    /** The playlist files, by name. Creates the folder the first time. Background thread. */
    static List<File> list(Context c) {
        File d = dir();
        if (!d.isDirectory() && d.mkdirs()) scan(c, d);
        File[] all = d.listFiles();
        List<File> out = new ArrayList<>();
        if (all != null) for (File f : all) if (f.isFile() && isPlaylist(f.getName())) out.add(f);
        final Collator coll = Collator.getInstance();
        Collections.sort(out, new Comparator<File>() {
            @Override public int compare(File a, File b) { return coll.compare(name(a), name(b)); }
        });
        return out;
    }

    /** Number of entries, for the list screen. Background thread. */
    static int count(File f) {
        try {
            int n = 0;
            for (String line : lines(readBytes(new FileInputStream(f)))) {
                if (line.isEmpty() || line.startsWith("#")) continue;
                n++;
            }
            return n;
        } catch (IOException e) {
            return 0;
        }
    }

    // ---- reading ----

    /** Background thread. known: the library by path (Tracks.library). */
    static List<Entry> read(File f, Map<String, Track> known) throws IOException {
        return parse(readBytes(new FileInputStream(f)), f.getParentFile(), known);
    }

    static List<Entry> parse(byte[] data, File base, Map<String, Track> known) {
        List<Entry> out = new ArrayList<>();
        Map<String, Track> bySuffix = null;
        int cue = 0;
        for (String line : lines(data)) {
            if (line.isEmpty()) continue;
            if (line.startsWith(CUE_TAG)) {
                try {
                    cue = Integer.parseInt(line.substring(CUE_TAG.length()).trim());
                } catch (NumberFormatException e) {
                    cue = 0;
                }
                continue;
            }
            if (line.startsWith("#")) continue;
            String path = absolute(line, base);
            Track t = null;
            if (path != null && Cue.isCue(path)) {
                if (cue > 0) {
                    t = Cue.track(path, cue, known);
                } else {
                    Cue.Album a = Cue.parse(path, known);
                    if (a != null) {
                        for (Track ct : a.tracks) {
                            Cue.Range r = Cue.range(ct);
                            out.add(new Entry(line, r != null ? r.number : 0, ct));
                        }
                        continue;
                    }
                }
            } else if (path != null) {
                t = known.get(path);
                if (t == null) t = Tracks.forFile(path, known);
                if (t == null) {
                    // moved or written on another machine: match the last folder and file name
                    if (bySuffix == null) bySuffix = suffixIndex(known);
                    t = bySuffix.get(suffix(path));
                }
            }
            out.add(new Entry(line, cue, t));
            cue = 0;
        }
        return out;
    }

    /** The songs of a playlist that can be played. */
    static List<Track> tracks(List<Entry> entries) {
        List<Track> out = new ArrayList<>(entries.size());
        for (Entry e : entries) if (e.track != null) out.add(e.track);
        return out;
    }

    private static String absolute(String line, File base) {
        String p = line.trim();
        if (p.regionMatches(true, 0, "file://", 0, 7)) {
            try {
                p = URLDecoder.decode(p.substring(7), "UTF-8");
            } catch (Exception e) {
                p = p.substring(7);
            }
        } else if (p.contains("://")) {
            return null; // streams are not for this player
        }
        p = p.replace('\\', '/');
        if (p.length() > 1 && p.charAt(1) == ':') return p; // a Windows drive: only the suffix match can help
        if (!p.startsWith("/")) p = (base != null ? base.getPath() : "") + "/" + p;
        return normalize(p);
    }

    /** Resolves "." and ".." without following links (the media database uses the plain form). */
    static String normalize(String p) {
        List<String> out = new ArrayList<>();
        for (String s : p.split("/")) {
            if (s.isEmpty() || ".".equals(s)) continue;
            if ("..".equals(s)) {
                if (!out.isEmpty()) out.remove(out.size() - 1);
            } else {
                out.add(s);
            }
        }
        StringBuilder b = new StringBuilder();
        for (String s : out) b.append('/').append(s);
        return b.length() == 0 ? "/" : b.toString();
    }

    private static String suffix(String path) {
        String p = path.replace('\\', '/');
        int last = p.lastIndexOf('/');
        int prev = last > 0 ? p.lastIndexOf('/', last - 1) : -1;
        return p.substring(prev + 1).toLowerCase(Locale.ROOT);
    }

    private static Map<String, Track> suffixIndex(Map<String, Track> known) {
        Map<String, Track> m = new HashMap<>(known.size() * 2);
        for (Track t : known.values()) m.put(suffix(t.path), t);
        return m;
    }

    static byte[] readBytes(InputStream in) throws IOException {
        try {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            byte[] buf = new byte[16 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) {
                b.write(buf, 0, n);
                if (b.size() > 8 << 20) throw new IOException("too large for a playlist");
            }
            return b.toByteArray();
        } finally {
            in.close();
        }
    }

    private static List<String> lines(byte[] data) {
        List<String> out = new ArrayList<>();
        for (String l : Cue.decode(data).split("\r\n|\r|\n")) out.add(l.trim());
        return out;
    }

    // ---- writing ----

    /** Background thread. Writes the whole playlist (atomically) and tells the media scanner. */
    static void write(Context c, File f, List<Entry> entries) throws IOException {
        File tmp = new File(f.getParentFile(), "." + f.getName() + ".tmp");
        Writer w = new OutputStreamWriter(new FileOutputStream(tmp), UTF8);
        try {
            w.write("#EXTM3U\n");
            for (Entry e : entries) w.write(lineFor(e, f.getParentFile()));
        } finally {
            w.close();
        }
        if (!tmp.renameTo(f)) {
            tmp.delete();
            throw new IOException("cannot save " + f);
        }
        scan(c, f);
    }

    /** Adds songs at the end without rewriting the file. Background thread. */
    static void append(Context c, File f, List<Track> tracks) throws IOException {
        boolean fresh = !f.isFile() || f.length() == 0;
        // a file without a final newline would glue our first line to its last
        boolean needsBreak = false;
        if (!fresh) {
            byte[] all = readBytes(new FileInputStream(f));
            needsBreak = all.length > 0 && all[all.length - 1] != '\n';
        }
        Writer w = new OutputStreamWriter(new FileOutputStream(f, true), UTF8);
        try {
            if (fresh) w.write("#EXTM3U\n");
            else if (needsBreak) w.write("\n");
            for (Track t : tracks) w.write(lineFor(entryFor(t), f.getParentFile()));
        } finally {
            w.close();
        }
        scan(c, f);
    }

    static Entry entryFor(Track t) {
        Cue.Range r = Cue.range(t);
        return r != null ? new Entry(r.cuePath, r.number, t) : new Entry(t.path, 0, t);
    }

    private static String oneLine(String s) { return s.replace('\r', ' ').replace('\n', ' '); }

    private static String lineFor(Entry e, File base) {
        StringBuilder b = new StringBuilder();
        Track t = e.track;
        if (t != null) {
            b.append("#EXTINF:").append(t.durationMs > 0 ? t.durationMs / 1000 : -1).append(',');
            // one line per entry: multi-value tags may hold line breaks
            if (!t.artist.isEmpty()) b.append(oneLine(t.artist)).append(" - ");
            b.append(oneLine(t.title)).append('\n');
        }
        String path;
        if (t == null) path = e.line;
        else {
            Cue.Range r = Cue.range(t);
            path = relative(r != null ? r.cuePath : t.path, base);
        }
        if (e.cueNumber > 0) b.append(CUE_TAG).append(e.cueNumber).append('\n');
        return b.append(path).append('\n').toString();
    }

    /** "../Music/x.flac" when the song shares the storage with the playlist, else the full path. */
    static String relative(String path, File base) {
        if (base == null) return path;
        // only songs on the same storage as the Playlists folder travel well as relative paths
        File root = dir().getParentFile();
        if (root == null || !normalize(path).startsWith(normalize(root.getPath()) + "/")) return path;
        String[] a = normalize(base.getPath()).split("/");
        String[] p = normalize(path).split("/");
        int common = 0;
        while (common < a.length && common < p.length - 1 && a[common].equals(p[common])) common++;
        StringBuilder b = new StringBuilder();
        for (int i = common; i < a.length; i++) b.append("../");
        for (int i = common; i < p.length; i++) {
            if (i > common) b.append('/');
            b.append(p[i]);
        }
        return b.toString();
    }

    // ---- files ----

    /** A file name that works on the card and on Windows. Empty when nothing usable is left. */
    static String clean(String name) {
        return name.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").trim();
    }

    /** Background thread. Fails if the name is empty or taken. */
    static File create(Context c, String name) throws IOException {
        String n = clean(name);
        if (n.isEmpty()) throw new IOException("empty name");
        File d = dir();
        d.mkdirs();
        File f = new File(d, n + ".m3u8");
        if (exists(n)) throw new IOException("exists");
        write(c, f, Collections.<Entry>emptyList());
        return f;
    }

    private static boolean exists(String name) {
        return new File(dir(), name + ".m3u8").exists() || new File(dir(), name + ".m3u").exists();
    }

    static File rename(Context c, File f, String name) throws IOException {
        String n = clean(name);
        if (n.isEmpty()) throw new IOException("empty name");
        String ext = f.getName().substring(f.getName().lastIndexOf('.'));
        File to = new File(f.getParentFile(), n + ext);
        if (to.equals(f)) return f;
        if (exists(n) && !n.equalsIgnoreCase(name(f))) throw new IOException("exists");
        if (!f.renameTo(to)) throw new IOException("cannot rename");
        scan(c, f);
        scan(c, to);
        return to;
    }

    static boolean delete(Context c, File f) {
        boolean ok = f.delete();
        scan(c, f);
        return ok;
    }

    /**
     * Copies a picked playlist into the folder (paths resolved against where it came from, so
     * relative entries keep working). Background thread. Returns the new file.
     */
    static File importFrom(Context c, Uri u) throws IOException {
        String path = OpenWith.localPath(c, u);
        File src = path != null ? new File(path) : null;
        if (src != null && dir().equals(src.getParentFile())) return src; // already here
        InputStream in = src != null && src.isFile() ? new FileInputStream(src) : c.getContentResolver().openInputStream(u);
        if (in == null) throw new IOException("unreadable");
        byte[] data = readBytes(in);
        String display = src != null ? src.getName() : OpenWith.displayName(c, u);
        String base = clean(display != null ? display.replaceAll("(?i)\\.m3u8?$", "") : "Imported");
        if (base.isEmpty()) base = "Imported";
        String n = base;
        for (int i = 2; exists(n); i++) n = base + " " + i;
        List<Entry> entries = parse(data, src != null ? src.getParentFile() : Environment.getExternalStorageDirectory(),
                Tracks.library(c));
        File d = dir();
        d.mkdirs();
        File f = new File(d, n + ".m3u8");
        write(c, f, entries);
        return f;
    }

    /** .m3u / .m3u8 files elsewhere on the device, for the in-app Import list. Background thread. */
    static List<String> findElsewhere(Context c) {
        List<String> out = new ArrayList<>();
        android.database.Cursor cur = null;
        try {
            String col = android.provider.MediaStore.Files.FileColumns.DATA;
            cur = c.getContentResolver().query(android.provider.MediaStore.Files.getContentUri("external"),
                    new String[] {col}, col + " LIKE '%.m3u' OR " + col + " LIKE '%.m3u8'", null, col);
            String here = normalize(dir().getPath()) + "/";
            while (cur != null && cur.moveToNext()) {
                String p = cur.getString(0);
                if (p != null && !normalize(p).startsWith(here) && new File(p).isFile()) out.add(p);
            }
        } catch (RuntimeException ignored) {
            // no files table: nothing to offer
        } finally {
            if (cur != null) cur.close();
        }
        return out;
    }

    private static void scan(Context c, File f) {
        MediaScannerConnection.scanFile(c.getApplicationContext(), new String[] {f.getPath()}, null, null);
    }

    /** All playlist names, for the "Add to playlist" chooser. Background thread. */
    static List<String> names(List<File> files) {
        List<String> out = new ArrayList<>(files.size());
        for (File f : files) out.add(name(f));
        return out;
    }
}
