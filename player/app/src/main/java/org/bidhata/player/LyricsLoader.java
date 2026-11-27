package org.bidhata.player;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;

/**
 * Finds lyrics for a song, in this order:
 *   1. a .lrc next to the file (same name)
 *   2. lyrics we downloaded earlier (app files, never next to the music)
 *   3. lyrics in the file's tags
 *   4. LRCLib, if the user allows it and we are on Wi-Fi
 * Blocking: call from a background thread, and only when the lyrics are about to be shown.
 * local() covers 1-3 and is quick; online() is step 4 and may wait on the network.
 */
final class LyricsLoader {
    private LyricsLoader() { }

    static final String PREF_DOWNLOAD = "np.lyrics_download";
    /** a song LRCLib does not know is asked again after a week */
    private static final long MISS_RETRY_MS = 7L * 24 * 3600 * 1000;
    private static final int MAX_BYTES = 512 * 1024;

    /** Result of a look-up: lyrics, or null plus why there are none. */
    static final class Result {
        Lyrics lyrics;
        /** true when an online look-up would have been possible but Wi-Fi was off */
        boolean needsWifi;
    }

    /** Local sources only (cheap). */
    static Lyrics local(Context c, Track t) {
        Lyrics l = sidecar(t.path);
        if (l != null) { l.source = Lyrics.FROM_FILE; return l; }
        File cached = cacheFile(c, t, ".lrc");
        if (cached.isFile()) {
            l = Lyrics.parse(read(cached));
            if (l != null) { l.source = Lyrics.FROM_ONLINE; return l; }
        }
        try {
            l = Lyrics.parse(Engine.embeddedLyrics(t.path));
        } catch (Throwable e) {
            l = null;
        }
        if (l != null) l.source = Lyrics.FROM_TAGS;
        return l;
    }

    /** The online step, for when local() found nothing. */
    static Result online(Context c, Track t) {
        Result r = new Result();
        if (!Prefs.get(c).getBoolean(PREF_DOWNLOAD, false)) return r;
        File miss = cacheFile(c, t, ".none");
        if (miss.isFile() && System.currentTimeMillis() - miss.lastModified() < MISS_RETRY_MS) return r;
        if (!onWifi(c)) {
            r.needsWifi = true;
            return r;
        }
        String text;
        try {
            text = lrclib(t);
        } catch (Exception e) {
            return r; // network trouble: try again next time
        }
        if (text == null) {
            touch(miss);
            return r;
        }
        Lyrics l = Lyrics.parse(text);
        if (l == null) {
            touch(miss);
            return r;
        }
        l.source = Lyrics.FROM_ONLINE;
        write(cacheFile(c, t, ".lrc"), l.toLrc());
        miss.delete();
        r.lyrics = l;
        return r;
    }

    private static Lyrics sidecar(String path) {
        int dot = path.lastIndexOf('.');
        String base = dot > path.lastIndexOf('/') ? path.substring(0, dot) : path;
        for (String ext : new String[] { ".lrc", ".LRC", ".Lrc" }) {
            File f = new File(base + ext);
            if (f.isFile()) return Lyrics.parse(read(f));
        }
        return null;
    }

    static boolean onWifi(Context c) {
        ConnectivityManager cm = (ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE);
        NetworkInfo n = cm != null ? cm.getActiveNetworkInfo() : null;
        return n != null && n.isConnected() && n.getType() == ConnectivityManager.TYPE_WIFI;
    }

    // ---- LRCLib (https://lrclib.net, free, no key) ----

    /** Lyrics text, null if LRCLib has none; throws on network errors (not remembered as a miss). */
    private static String lrclib(Track t) throws Exception {
        long sec = t.durationMs / 1000;
        if (!t.artist.isEmpty()) {
            String q = "track_name=" + enc(t.title) + "&artist_name=" + enc(t.artist)
                    + (t.album.isEmpty() ? "" : "&album_name=" + enc(t.album))
                    + (sec > 0 ? "&duration=" + sec : "");
            String body = get("https://lrclib.net/api/get?" + q);
            if (body != null) {
                String s = pick(new JSONObject(body));
                if (s != null) return s;
            }
        }
        // search; untagged files only have a file name, so search for that
        String q = t.artist.isEmpty() ? "q=" + enc(cleanName(t.title))
                : "track_name=" + enc(t.title) + "&artist_name=" + enc(t.artist);
        String body = get("https://lrclib.net/api/search?" + q);
        if (body == null) return null;
        JSONArray hits = new JSONArray(body);
        String best = null;
        for (int i = 0; i < hits.length() && i < 20; i++) {
            JSONObject h = hits.getJSONObject(i);
            // wrong lyrics are worse than none: the length has to match
            if (sec > 0 && Math.abs(h.optDouble("duration", -100) - sec) > 2) continue;
            String s = pick(h);
            if (s == null) continue;
            if (h.optString("syncedLyrics", "").trim().length() > 0) return s;
            if (best == null) best = s;
        }
        return best;
    }

    private static String pick(JSONObject o) {
        if (o.optBoolean("instrumental", false)) return null;
        String s = o.isNull("syncedLyrics") ? "" : o.optString("syncedLyrics", "");
        if (s.trim().isEmpty()) s = o.isNull("plainLyrics") ? "" : o.optString("plainLyrics", "");
        return s.trim().isEmpty() ? null : s;
    }

    /** "01 - Artist - Song.flac" style names, minus the track number. */
    private static String cleanName(String n) {
        int dot = n.lastIndexOf('.');
        if (dot > 0 && n.length() - dot <= 5) n = n.substring(0, dot);
        return n.replaceFirst("^\\d{1,3}\\s*[-._)]?\\s*", "").replace('_', ' ').trim();
    }

    private static String enc(String s) throws Exception { return URLEncoder.encode(s, "UTF-8"); }

    /** Body of a 200 answer, null for 404; throws for anything else (busy, rate limited, offline). */
    private static String get(String url) throws Exception {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        try {
            h.setConnectTimeout(8000);
            h.setReadTimeout(8000);
            h.setRequestProperty("User-Agent", "BidhataPlayer/0.1 (Android music player)");
            h.setRequestProperty("Accept", "application/json");
            int code = h.getResponseCode();
            if (code == 404) return null;
            if (code != 200) throw new java.io.IOException("lrclib " + code);
            return new String(readAll(h.getInputStream()), "UTF-8");
        } finally {
            h.disconnect();
        }
    }

    // ---- small file helpers ----

    private static File cacheFile(Context c, Track t, String ext) {
        File d = new File(c.getFilesDir(), "lyrics");
        d.mkdirs();
        return new File(d, CoverStore.safe(t.path) + ext);
    }

    private static String read(File f) {
        try (InputStream in = new FileInputStream(f)) {
            return Lyrics.decode(readAll(in));
        } catch (Exception e) {
            return null;
        }
    }

    private static byte[] readAll(InputStream in) throws java.io.IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) {
            out.write(buf, 0, n);
            if (out.size() > MAX_BYTES) break;
        }
        return out.toByteArray();
    }

    private static void write(File f, String s) {
        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write(s.getBytes("UTF-8"));
        } catch (Exception ignored) { }
    }

    private static void touch(File f) {
        try {
            new FileOutputStream(f).close();
            f.setLastModified(System.currentTimeMillis());
        } catch (Exception ignored) { }
    }
}
