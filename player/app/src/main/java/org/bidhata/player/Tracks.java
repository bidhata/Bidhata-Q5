package org.bidhata.player;

import android.content.Context;

import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Songs that do not come straight from the library list: files opened from a file manager,
 * playlist entries, CUE tracks and the saved queue. Every place the queue feature builds a
 * Track goes through make(), so a change to Track's constructor is fixed here once.
 */
final class Tracks {
    private Tracks() { }

    static final String[] AUDIO = {
        "mp3", "flac", "wav", "ogg", "oga", "opus", "m4a", "mp4", "aac", "alac", "ape", "wv", "dsf", "dff",
        "aiff", "aif", "wma", "mka", "tta", "mpc",
    };

    static Track make(long id, String path, String title, String artist, String album, long albumId, long durationMs) {
        return new Track(id, path, title, artist, album, albumId, durationMs);
    }

    /** A second queue entry for the same song (the queue tells entries apart by identity). */
    static Track copy(Track t) {
        return make(t.id, t.path, t.title, t.artist, t.album, t.albumId, t.durationMs);
    }

    /** Copies repeated objects so that every entry of the list is its own Track. */
    static List<Track> distinct(List<Track> in) {
        IdentityHashMap<Track, Boolean> seen = new IdentityHashMap<>();
        List<Track> out = new ArrayList<>(in.size());
        for (Track t : in) out.add(seen.put(t, Boolean.TRUE) == null ? t : copy(t));
        return out;
    }

    /** A stable negative id for songs the media database does not know (64-bit FNV-1a). */
    static long syntheticId(String key) {
        long h = 0xcbf29ce484222325L;
        for (int i = 0; i < key.length(); i++) {
            h ^= key.charAt(i);
            h *= 0x100000001b3L;
        }
        return -(h & 0x3fffffffffffffffL) - 2;
    }

    static boolean isAudio(String name) {
        int dot = name.lastIndexOf('.');
        if (dot < 0) return false;
        String ext = name.substring(dot + 1).toLowerCase(Locale.ROOT);
        for (String a : AUDIO) if (a.equals(ext)) return true;
        return false;
    }

    static Map<String, Track> byPath(List<Track> songs) {
        Map<String, Track> m = new HashMap<>(songs.size() * 2);
        for (Track t : songs) m.put(t.path, t);
        return m;
    }

    /** The library's songs keyed by path, loading the library first if nobody has. Background thread. */
    static Map<String, Track> library(Context c) {
        List<Track> all = Library.songs();
        if (all.isEmpty()) all = Library.load(c.getApplicationContext());
        return byPath(all);
    }

    /**
     * The library's entry for this file, or one built from its tags. Background thread (reads
     * the file). Null when the file does not exist.
     */
    static Track forFile(String path, Map<String, Track> known) {
        Track t = known != null ? known.get(path) : null;
        if (t != null) return t;
        File f = new File(path);
        if (!f.isFile()) return null;
        String title = null, artist = null, album = null;
        long duration = 0;
        try {
            String json = Engine.fileMetadata(path);
            if (json != null) {
                JSONObject o = new JSONObject(json);
                title = str(o, "title");
                artist = str(o, "artist");
                album = str(o, "album");
                duration = o.optLong("durationMs", 0);
            }
        } catch (Throwable ignored) {
            // unreadable tags: the file name will do
        }
        // its own cover identity (negative, like a library song without an album tag), so its embedded
        // picture is found and never mixed up with another opened file's
        return make(syntheticId(path), path, title, artist, album, syntheticId("album:" + path), duration);
    }

    private static String str(JSONObject o, String key) {
        return o.isNull(key) ? null : o.optString(key, null);
    }
}
