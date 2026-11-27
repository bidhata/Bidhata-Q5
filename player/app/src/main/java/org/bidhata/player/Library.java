package org.bidhata.player;

import android.content.Context;
import android.database.Cursor;
import android.provider.MediaStore;

import java.text.Collator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The music on the player, read from Android's media database (it already scans internal storage
 * and the SD card). Albums, artists and folders are grouped from the song list in memory: a few
 * thousand songs is small, and one query keeps the four views consistent.
 * Call load() off the main thread.
 */
final class Library {

    static final class Group {
        final String name;
        final String sub;
        final List<Track> tracks = new ArrayList<>();
        Group(String name, String sub) { this.name = name; this.sub = sub; }
    }

    private static volatile List<Track> songs = Collections.emptyList();

    private Library() { }

    static List<Track> songs() { return songs; }

    static synchronized List<Track> load(Context c) {
        String[] cols = {
            MediaStore.Audio.Media._ID, MediaStore.Audio.Media.DATA, MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST, MediaStore.Audio.Media.ALBUM, MediaStore.Audio.Media.ALBUM_ID,
            MediaStore.Audio.Media.DURATION,
        };
        List<Track> out = new ArrayList<>();
        Cursor cur = c.getContentResolver().query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, cols,
                MediaStore.Audio.Media.IS_MUSIC + " != 0", null, null);
        if (cur != null) {
            try {
                while (cur.moveToNext()) {
                    out.add(new Track(cur.getLong(0), cur.getString(1), cur.getString(2), cur.getString(3),
                            cur.getString(4), cur.getLong(5), cur.getLong(6)));
                }
            } finally {
                cur.close();
            }
        }
        final Collator coll = Collator.getInstance();
        Collections.sort(out, new Comparator<Track>() {
            @Override public int compare(Track a, Track b) { return coll.compare(a.title, b.title); }
        });
        songs = Collections.unmodifiableList(out);
        return songs;
    }

    static List<Group> albums() {
        Map<Long, Group> m = new LinkedHashMap<>();
        for (Track t : songs) {
            Group g = m.get(t.albumId);
            if (g == null) m.put(t.albumId, g = new Group(t.album.isEmpty() ? "Unknown album" : t.album, t.artist));
            g.tracks.add(t);
        }
        return sorted(m.values());
    }

    static List<Group> artists() {
        Map<String, Group> m = new LinkedHashMap<>();
        for (Track t : songs) {
            String key = t.artist.isEmpty() ? "Unknown artist" : t.artist;
            Group g = m.get(key);
            if (g == null) m.put(key, g = new Group(key, null));
            g.tracks.add(t);
        }
        return sorted(m.values());
    }

    static List<Group> folders() {
        Map<String, Group> m = new LinkedHashMap<>();
        for (Track t : songs) {
            String f = t.folder();
            Group g = m.get(f);
            if (g == null) m.put(f, g = new Group(f.substring(f.lastIndexOf('/') + 1), f));
            g.tracks.add(t);
        }
        return sorted(m.values());
    }

    private static List<Group> sorted(java.util.Collection<Group> groups) {
        List<Group> l = new ArrayList<>(groups);
        final Collator coll = Collator.getInstance();
        Collections.sort(l, new Comparator<Group>() {
            @Override public int compare(Group a, Group b) { return coll.compare(a.name, b.name); }
        });
        return l;
    }
}
