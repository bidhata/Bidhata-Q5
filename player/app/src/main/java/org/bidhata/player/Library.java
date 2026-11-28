package org.bidhata.player;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteStatement;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.provider.MediaStore;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.text.CollationKey;
import java.text.Collator;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The music on the player.
 *
 * Android's media database gives the file list quickly (it already watches internal storage and
 * the SD card); our own database (LibraryDb) remembers it, and a background pass then reads each new
 * or changed file's real tags with the engine. The list is usable from the first moment and simply
 * gets better as tags arrive.
 *
 * What a song shows: its own tags > Android's > the file name. Android invents an album named after
 * the folder for untagged files; those are treated as having no album at all.
 */
final class Library {

    // ---- sort orders (also the positions in the sort dialogs) ----
    static final int SONG_TITLE = 0, SONG_ARTIST = 1, SONG_ALBUM = 2, SONG_ADDED = 3, SONG_DURATION = 4;
    static final int ALBUM_NAME = 0, ALBUM_ARTIST = 1, ALBUM_YEAR = 2;
    static final int GROUP_NAME = 0, GROUP_SIZE = 1;
    private static final int BY_SIZE = 100;

    static final class Group {
        final String name;
        String sub;
        final List<Track> tracks = new ArrayList<>();
        /** sorts after everything else ("Singles", "Unknown artist") */
        boolean last;
        int year;
        String artist = "";
        CollationKey key;
        /** an album from a CUE sheet */
        boolean cue;
        Group(String name, String sub) { this.name = name; this.sub = sub; }
    }

    /** Main thread. */
    interface Listener {
        void onLibraryChanged();
        /** total 0 = nothing running */
        void onScanProgress(int done, int total);
    }

    interface ResultCallback { void onResult(int n); }

    private static final class Snap {
        final List<Track> songs;
        final Map<String, Track> byPath;
        final Map<Long, Track> byId;
        final Map<Long, List<Track>> byAlbum;
        Snap(List<Track> songs, Map<String, Track> byPath, Map<Long, Track> byId, Map<Long, List<Track>> byAlbum) {
            this.songs = songs; this.byPath = byPath; this.byId = byId; this.byAlbum = byAlbum;
        }
    }

    private static volatile Snap snap = new Snap(Collections.<Track>emptyList(), Collections.<String, Track>emptyMap(),
            Collections.<Long, Track>emptyMap(), Collections.<Long, List<Track>>emptyMap());
    private static volatile boolean loaded;
    private static boolean marksLoaded;

    private static final Set<String> favs = Collections.newSetFromMap(new ConcurrentHashMap<String, Boolean>());
    private static final Map<String, Integer> ratings = new ConcurrentHashMap<>();

    private static final Handler main = new Handler(Looper.getMainLooper());
    private static final List<Listener> listeners = new CopyOnWriteArrayList<>();
    private static final ExecutorService worker = Executors.newSingleThreadExecutor(new ThreadFactory() {
        @Override public Thread newThread(final Runnable r) {
            return new Thread(new Runnable() {
                @Override public void run() {
                    Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
                    r.run();
                }
            }, "library-scan");
        }
    });
    private static final AtomicBoolean refreshQueued = new AtomicBoolean();
    private static volatile int scanDone, scanTotal;
    private static final String PREF_SIG = "library.ms_sig";

    private Library() { }

    // ---------------------------------------------------------------- reading

    static List<Track> songs() { return snap.songs; }

    static boolean isLoaded() { return loaded; }

    static Track byPath(String path) { return path == null ? null : snap.byPath.get(path); }

    static Track byId(long id) { return snap.byId.get(id); }

    /** The songs sharing a cover identity (see Track.albumId), in album order; may be empty. */
    static List<Track> coverTracks(long albumId) {
        Snap s = snap;
        if (albumId < 0) {
            Track t = s.byId.get(-albumId);
            return t == null ? Collections.<Track>emptyList() : Collections.singletonList(t);
        }
        List<Track> l = s.byAlbum.get(albumId);
        return l == null ? Collections.<Track>emptyList() : l;
    }

    /**
     * Blocking: the library as last known (our database), or Android's list on the very first run.
     * Call off the main thread. Does not read tags; refresh() does that in the background.
     */
    static synchronized List<Track> load(Context c) {
        if (loaded) return snap.songs;
        Context app = c.getApplicationContext();
        if (!readFromDb(app) || snap.songs.isEmpty()) {
            syncMediaStore(app);
            readFromDb(app);
        }
        loaded = true;
        return snap.songs;
    }

    /** After anything changed the database: rebuild the in-memory library and tell the screens. */
    static synchronized void reload(Context c) {
        readFromDb(c.getApplicationContext());
        loaded = true;
        notifyChanged();
    }

    private static final String[] SONG_COLS = {
        "path", "id", "ms_album_id", "added", "m_title", "m_artist", "m_album", "m_album_artist", "m_year",
        "m_track", "m_duration", "read", "t_title", "t_artist", "t_album", "t_genre", "t_year", "t_track",
        "t_disc", "t_duration", "format", "bit_depth", "sample_rate", "bitrate", "size",
        "rg_track_gain", "rg_track_peak", "rg_album_gain", "rg_album_peak",
    };

    private static boolean readFromDb(Context c) {
        SQLiteDatabase db;
        try {
            db = LibraryDb.get(c);
        } catch (RuntimeException e) {
            return false;
        }
        Collator coll = collator();
        Map<String, Boolean> mounted = new HashMap<>();
        List<Track> out = new ArrayList<>();
        Cursor cur = db.query("songs", SONG_COLS, null, null, null, null, null);
        try {
            while (cur.moveToNext()) {
                // SD card out: keep its rows, just don't offer songs that cannot play
                if (!mounted(cur.getString(0), mounted)) continue;
                out.add(fromRow(cur, coll));
            }
        } finally {
            cur.close();
        }
        Collections.sort(out, BY_TITLE);
        Map<String, Track> byPath = new HashMap<>(out.size() * 2);
        Map<Long, Track> byId = new HashMap<>(out.size() * 2);
        Map<Long, List<Track>> byAlbum = new HashMap<>();
        for (Track t : out) {
            byPath.put(t.path, t);
            byId.put(t.id, t);
            if (t.albumId > 0) {
                List<Track> l = byAlbum.get(t.albumId);
                if (l == null) byAlbum.put(t.albumId, l = new ArrayList<>());
                l.add(t);
            }
        }
        for (List<Track> l : byAlbum.values()) Collections.sort(l, IN_ALBUM);

        Set<String> f = new HashSet<>();
        Map<String, Integer> r = new HashMap<>();
        Cursor m = db.rawQuery("SELECT path, fav, rating FROM marks", null);
        try {
            while (m.moveToNext()) {
                if (m.getInt(1) != 0) f.add(m.getString(0));
                if (m.getInt(2) > 0) r.put(m.getString(0), m.getInt(2));
            }
        } finally {
            m.close();
        }
        // only add: a heart set a moment ago may not have reached the database yet,
        // and removals only ever happen through setFavourite/setRating
        if (!marksLoaded) {
            favs.addAll(f);
            ratings.putAll(r);
            marksLoaded = true;
        }

        // CUE sheets: each track becomes a song of its own (and an album, see albums()); the single
        // big audio file it splits stops showing as one long song. Built before publishing, so no
        // screen ever sees the image file appear and vanish.
        List<Cue.Album> cues = Cue.albums(c, byPath);
        if (!cues.isEmpty()) {
            Set<String> images = new HashSet<>();
            for (Cue.Album a : cues) images.addAll(a.audioPaths);
            List<Track> kept = new ArrayList<>(out.size());
            for (Track t : out) {
                if (images.contains(t.path)) byPath.remove(t.path); else kept.add(t);
            }
            for (Cue.Album a : cues) {
                for (Track t : a.tracks) {
                    kept.add(t);
                    byPath.put(key(t), t);
                    byId.put(t.id, t);
                }
                byAlbum.put(a.tracks.isEmpty() ? 0 : a.tracks.get(0).albumId, a.tracks);
            }
            Collections.sort(kept, BY_TITLE);
            out = kept;
        }
        cueAlbums = Collections.unmodifiableList(cues);
        snap = new Snap(Collections.unmodifiableList(out), byPath, byId, byAlbum);
        return true;
    }

    /**
     * The identity of a song for hearts, ratings and plays: its path, or for a CUE track the sheet
     * and track number (all tracks of a sheet share one audio file).
     */
    static String key(Track t) {
        Cue.Range r = Cue.range(t);
        return r == null ? t.path : r.cuePath + "#" + r.number;
    }

    /** CUE albums found by the last load (their tracks play ranges of one file). */
    private static volatile List<Cue.Album> cueAlbums = Collections.emptyList();

    private static Track fromRow(Cursor cur, Collator coll) {
        String path = cur.getString(0);
        long id = cur.getLong(1);
        boolean read = cur.getInt(11) != 0;
        String base = Track.baseName(path);
        String folder = path.substring(0, Math.max(0, path.lastIndexOf('/')));
        String folderName = folder.substring(folder.lastIndexOf('/') + 1);

        String mTitle = clean(cur.getString(4)), mArtist = clean(cur.getString(5));
        String mAlbum = clean(cur.getString(6)), mAlbumArtist = clean(cur.getString(7));
        String tTitle = read ? clean(cur.getString(12)) : "", tArtist = read ? clean(cur.getString(13)) : "";
        String tAlbum = read ? clean(cur.getString(14)) : "";

        // Android uses the bare file name as the title when there is no tag
        String title = !tTitle.isEmpty() ? tTitle
                : !mTitle.isEmpty() && !mTitle.equals(base) ? mTitle : Track.prettyName(path);
        String artist = !tArtist.isEmpty() ? tArtist : mArtist;
        // ...and the folder name as the album; a real tag may match the folder too, so trust the file
        String album = !tAlbum.isEmpty() ? tAlbum : !mAlbum.equals(folderName) ? mAlbum : "";
        long albumId = album.isEmpty() ? -id : albumId(album, mAlbumArtist, folder);
        long mDur = cur.getLong(10), tDur = cur.getLong(19);

        Track t = new Track(id, path, title, artist, album, albumId, read && tDur > 0 ? tDur : mDur);
        t.albumChecked = true;
        t.msAlbumId = cur.getLong(2);
        t.addedMs = cur.getLong(3);
        t.albumArtist = mAlbumArtist;
        int mTrack = cur.getInt(9);
        t.year = read && cur.getInt(16) > 0 ? cur.getInt(16) : cur.getInt(8);
        t.trackNo = read && cur.getInt(17) > 0 ? cur.getInt(17) : mTrack % 1000;
        t.discNo = read && cur.getInt(18) > 0 ? cur.getInt(18) : mTrack / 1000;
        t.genre = clean(cur.getString(15));
        t.format = clean(cur.getString(20));
        t.bitDepth = cur.getInt(21);
        t.sampleRate = cur.getInt(22);
        t.bitrate = cur.getInt(23);
        t.sizeBytes = cur.getLong(24);
        if (!cur.isNull(25)) t.rgTrackGain = cur.getFloat(25);
        if (!cur.isNull(26)) t.rgTrackPeak = cur.getFloat(26);
        if (!cur.isNull(27)) t.rgAlbumGain = cur.getFloat(27);
        if (!cur.isNull(28)) t.rgAlbumPeak = cur.getFloat(28);
        t.titleKey = coll.getCollationKey(title);
        t.artistKey = coll.getCollationKey(artist);
        t.albumKey = coll.getCollationKey(album);
        return t;
    }

    /** Stable id for a real album, above the range of Android's ids so the two never mix. */
    private static long albumId(String album, String albumArtist, String folder) {
        // without an album artist, "Greatest Hits" in two folders are two albums
        String key = album.toLowerCase(Locale.ROOT) + "|"
                + (albumArtist.isEmpty() ? "dir:" + folder : albumArtist.toLowerCase(Locale.ROOT));
        return (key.hashCode() & 0xffffffffL) | (1L << 33);
    }

    private static String clean(String s) {
        if (s == null) return "";
        s = s.replace("\u0000", "").trim();
        return "<unknown>".equals(s) ? "" : s;
    }

    /** "/storage/1F23-1E3C/Music/a.mp3" -> "/storage/1F23-1E3C": the volume the file lives on. */
    static String volumeRoot(String path) {
        String[] p = path.split("/");
        if (p.length > 4 && "storage".equals(p[1]) && "emulated".equals(p[2])) return "/storage/emulated/" + p[3];
        if (p.length > 3 && ("storage".equals(p[1]) || "mnt".equals(p[1]))) return "/" + p[1] + "/" + p[2];
        return "/";
    }

    private static boolean mounted(String path, Map<String, Boolean> cache) {
        String root = volumeRoot(path);
        Boolean m = cache.get(root);
        if (m == null) {
            String[] list = new File(root).list();
            cache.put(root, m = list != null && list.length > 0);
        }
        return m;
    }

    // ---------------------------------------------------------------- refreshing

    static void addListener(Listener l) { if (!listeners.contains(l)) listeners.add(l); }

    static void removeListener(Listener l) { listeners.remove(l); }

    static int scanDone() { return scanDone; }

    static int scanTotal() { return scanTotal; }

    private static void notifyChanged() {
        main.post(new Runnable() {
            @Override public void run() { for (Listener l : listeners) l.onLibraryChanged(); }
        });
    }

    private static void progress(final int done, final int total) {
        scanDone = done;
        scanTotal = total;
        main.post(new Runnable() {
            @Override public void run() { for (Listener l : listeners) l.onScanProgress(done, total); }
        });
    }

    /**
     * In the background: catch up with Android's media database (only if it changed, unless
     * force), then read the tags of new or changed files. Cheap when nothing changed.
     */
    /** Covers, lyrics and waveforms cached on internal storage: keep them under a size cap. */
    private static void pruneCaches(Context c) {
        prune(new File(c.getFilesDir(), "embedded"), 48L << 20);
        prune(new File(c.getFilesDir(), "waveform"), 8L << 20);
        prune(new File(c.getFilesDir(), "lyrics"), 8L << 20);
    }

    /** Oldest files go first until the folder is under max bytes. */
    private static void prune(File dir, long max) {
        File[] f = dir.listFiles();
        if (f == null) return;
        long total = 0;
        for (File x : f) total += x.length();
        if (total <= max) return;
        java.util.Arrays.sort(f, new java.util.Comparator<File>() {
            @Override public int compare(File a, File b) { return Long.compare(a.lastModified(), b.lastModified()); }
        });
        for (File x : f) {
            if (total <= max * 3 / 4) break;
            total -= x.length();
            x.delete();
        }
    }

    static void refresh(Context c, final boolean force) {
        final Context app = c.getApplicationContext();
        if (!refreshQueued.compareAndSet(false, true) && !force) return;
        worker.execute(new Runnable() {
            @Override public void run() {
                refreshQueued.set(false);
                try {
                    load(app);
                    pruneCaches(app);
                    if (force || mediaStoreSignature(app) != Prefs.get(app).getLong(PREF_SIG, 0)) {
                        boolean changed;
                        synchronized (Library.class) { changed = syncMediaStore(app); }
                        if (changed) reload(app);
                    }
                    readTags(app);
                } catch (RuntimeException e) {
                    android.util.Log.w("Library", "refresh", e);
                    progress(0, 0);
                }
            }
        });
    }

    /** Folders on internal storage that hold the player's own recordings, not music. */
    private static final String[] RECORDING_DIRS = {"Recordings", "FM Recording"};

    private static Cursor queryMediaStore(Context c, String[] cols) {
        // Android files recorder and FM recordings as music too: keep them out of the library
        // (they stay playable from the Files app and the Recorder)
        String base = android.os.Environment.getExternalStorageDirectory().getPath() + "/";
        StringBuilder sel = new StringBuilder(MediaStore.Audio.Media.IS_MUSIC + " != 0");
        String[] args = new String[RECORDING_DIRS.length];
        for (int i = 0; i < RECORDING_DIRS.length; i++) {
            sel.append(" AND ").append(MediaStore.Audio.Media.DATA).append(" NOT LIKE ?");
            args[i] = base + RECORDING_DIRS[i] + "/%";
        }
        return c.getContentResolver().query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, cols,
                sel.toString(), args, null);
    }

    /** A cheap fingerprint of Android's song list: changes when a song is added, removed or rewritten. */
    private static long mediaStoreSignature(Context c) {
        Cursor cur = queryMediaStore(c, new String[] {MediaStore.Audio.Media._ID, MediaStore.Audio.Media.DATE_MODIFIED});
        if (cur == null) return 0;
        long sig = 17;
        try {
            while (cur.moveToNext()) sig = sig * 31 + cur.getLong(0) * 1000003L + cur.getLong(1);
        } finally {
            cur.close();
        }
        return sig;
    }

    private static final String[] MS_COLS = {
        MediaStore.Audio.Media._ID, MediaStore.Audio.Media.DATA, MediaStore.Audio.Media.TITLE,
        MediaStore.Audio.Media.ARTIST, MediaStore.Audio.Media.ALBUM, MediaStore.Audio.Media.ALBUM_ID,
        MediaStore.Audio.Media.DURATION, MediaStore.Audio.Media.DATE_ADDED, MediaStore.Audio.Media.DATE_MODIFIED,
        MediaStore.Audio.Media.YEAR, MediaStore.Audio.Media.TRACK,
        "album_artist", // present on Android 6, just not public API
    };

    /** Brings our songs table in line with Android's list. True if anything changed. Not main thread. */
    private static boolean syncMediaStore(Context c) {
        Cursor cur;
        try {
            cur = queryMediaStore(c, MS_COLS);
        } catch (RuntimeException e) {
            cur = queryMediaStore(c, java.util.Arrays.copyOf(MS_COLS, MS_COLS.length - 1));
        }
        if (cur == null) return false; // media database unavailable: change nothing
        boolean hasAlbumArtist = cur.getColumnCount() == MS_COLS.length;
        SQLiteDatabase db = LibraryDb.get(c);

        // what we know: path -> {id, ms_modified, source}
        Map<String, long[]> known = new HashMap<>();
        Cursor k = db.rawQuery("SELECT path, id, ms_modified, source FROM songs", null);
        try {
            while (k.moveToNext()) known.put(k.getString(0), new long[] {k.getLong(1), k.getLong(2), k.getLong(3)});
        } finally {
            k.close();
        }

        boolean changed = false, rewritten = false;
        long sig = 17;
        db.beginTransaction();
        try {
            SQLiteStatement ins = db.compileStatement("INSERT OR IGNORE INTO songs (path, id, source, ms_album_id,"
                    + " ms_modified, added, m_title, m_artist, m_album, m_album_artist, m_year, m_track, m_duration)"
                    + " VALUES (?, ?, 0, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)");
            // read * 0 = the file changed, read its tags again
            SQLiteStatement upd = db.compileStatement("UPDATE songs SET id = ?, source = 0, ms_album_id = ?,"
                    + " ms_modified = ?, added = ?, m_title = ?, m_artist = ?, m_album = ?, m_album_artist = ?,"
                    + " m_year = ?, m_track = ?, m_duration = ?, read = read * ? WHERE path = ?");
            while (cur.moveToNext()) {
                long id = cur.getLong(0);
                String path = cur.getString(1);
                if (path == null) continue;
                long modified = cur.getLong(8) * 1000;
                sig = sig * 31 + id * 1000003L + cur.getLong(8);
                long[] was = known.remove(path);
                SQLiteStatement s;
                int o; // the insert binds path and id first, the update only id
                if (was == null) {
                    s = ins;
                    s.clearBindings();
                    s.bindString(1, path);
                    s.bindLong(2, id);
                    o = 1;
                } else if (was[0] != id || was[1] != modified || was[2] != 0) {
                    boolean fileChanged = was[1] != modified;
                    if (fileChanged) {
                        forgetCover(c, path);
                        rewritten = true;
                    }
                    s = upd;
                    s.clearBindings();
                    s.bindLong(1, id);
                    s.bindLong(12, fileChanged ? 0 : 1);
                    s.bindString(13, path);
                    o = 0;
                } else {
                    continue;
                }
                s.bindLong(2 + o, cur.getLong(5));
                s.bindLong(3 + o, modified);
                s.bindLong(4 + o, cur.getLong(7) * 1000);
                bind(s, 5 + o, cur.getString(2));
                bind(s, 6 + o, cur.getString(3));
                bind(s, 7 + o, cur.getString(4));
                bind(s, 8 + o, hasAlbumArtist ? cur.getString(11) : null);
                s.bindLong(9 + o, cur.getLong(9));
                s.bindLong(10 + o, cur.getLong(10));
                s.bindLong(11 + o, cur.getLong(6));
                s.executeUpdateDelete();
                changed = true;
            }
            // no longer in Android's list
            Map<String, Boolean> mounted = new HashMap<>();
            for (Map.Entry<String, long[]> e : known.entrySet()) {
                String path = e.getKey();
                if (!mounted(path, mounted)) continue; // card out: away, not gone
                boolean deepScanFind = e.getValue()[2] == 1;
                if (deepScanFind && new File(path).exists()) continue;
                db.delete("songs", "path = ?", new String[] {path});
                forgetCover(c, path);
                changed = true;
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
            cur.close();
        }
        Prefs.get(c).edit().putLong(PREF_SIG, sig).apply();
        if (rewritten) Art.forget();
        return changed;
    }

    private static void forgetCover(Context c, String path) {
        CoverStore.embeddedCache(c, new Track(0, path, null, null, null, 0, 0)).delete();
    }

    private static void bind(SQLiteStatement s, int i, String v) {
        if (v == null) s.bindNull(i); else s.bindString(i, v);
    }

    /** Reads the tags of every file not read yet, in small transactions, reporting progress. */
    private static void readTags(Context c) {
        SQLiteDatabase db = LibraryDb.get(c);
        List<String> todo = new ArrayList<>();
        Cursor cur = db.rawQuery("SELECT path FROM songs WHERE read = 0", null);
        try {
            while (cur.moveToNext()) todo.add(cur.getString(0));
        } finally {
            cur.close();
        }
        if (todo.isEmpty()) {
            if (scanTotal != 0) progress(0, 0);
            return;
        }
        Map<String, Boolean> mounted = new HashMap<>();
        int total = todo.size();
        progress(0, total);
        long lastReload = System.currentTimeMillis();
        final int batch = 16;
        for (int i = 0; i < total; i += batch) {
            db.beginTransaction();
            try {
                for (int j = i; j < Math.min(total, i + batch); j++) {
                    String path = todo.get(j);
                    if (!mounted(path, mounted)) continue;
                    String json = null;
                    try {
                        json = Engine.fileMetadata(path);
                    } catch (Throwable ignored) {
                        // unreadable: still mark it read, or it would be retried forever
                    }
                    ContentValues v = tagValues(json);
                    v.put("read", 1);
                    db.update("songs", v, "path = ?", new String[] {path});
                }
                db.setTransactionSuccessful();
            } finally {
                db.endTransaction();
            }
            int done = Math.min(total, i + batch);
            progress(done, total);
            // show the better names now and then, not after every file (rebuilding costs)
            if (done < total && System.currentTimeMillis() - lastReload > 8000) {
                reload(c);
                lastReload = System.currentTimeMillis();
            }
        }
        reload(c);
        progress(0, 0);
    }

    /** Engine.fileMetadata JSON -> the t_* columns and format details. */
    private static ContentValues tagValues(String json) {
        ContentValues v = new ContentValues();
        if (json == null) return v;
        try {
            JSONObject o = new JSONObject(json);
            v.put("t_title", str(o, "title"));
            v.put("t_artist", str(o, "artist"));
            v.put("t_album", str(o, "album"));
            v.put("t_genre", str(o, "genre"));
            v.put("t_year", o.optInt("year", 0));
            v.put("t_track", o.optInt("track", 0));
            v.put("t_disc", o.optInt("disc", 0));
            v.put("t_duration", o.optLong("durationMs", 0));
            v.put("format", str(o, "format"));
            v.put("bit_depth", o.optInt("bitDepth", 0));
            v.put("sample_rate", o.optInt("sampleRate", 0));
            v.put("bitrate", o.optInt("bitrate", 0));
            v.put("size", o.optLong("fileSize", 0));
            v.put("modified", o.optLong("lastModified", 0));
            real(v, "rg_track_gain", o, "rgTrackGain");
            real(v, "rg_track_peak", o, "rgTrackPeak");
            real(v, "rg_album_gain", o, "rgAlbumGain");
            real(v, "rg_album_peak", o, "rgAlbumPeak");
        } catch (Exception ignored) {
            // malformed: keep what Android said
        }
        return v;
    }

    private static String str(JSONObject o, String k) {
        if (o.isNull(k)) return null;
        String s = o.optString(k, "").replace("\u0000", "").trim();
        return s.isEmpty() ? null : s;
    }

    private static void real(ContentValues v, String col, JSONObject o, String k) {
        double d = o.optDouble(k, Double.NaN);
        if (Double.isNaN(d)) v.putNull(col); else v.put(col, d);
    }

    /**
     * Deep scan: music under root that Android's media database missed (slow: opens every file).
     * The result (new songs, or -1 on failure) arrives on the main thread.
     */
    static void deepScan(Context c, final String root, final ResultCallback done) {
        final Context app = c.getApplicationContext();
        worker.execute(new Runnable() {
            @Override public void run() {
                int found = -1;
                try {
                    found = deepScanNow(app, root);
                } catch (Throwable e) {
                    android.util.Log.w("Library", "deep scan", e);
                }
                final int n = found;
                main.post(new Runnable() { @Override public void run() { done.onResult(n); } });
            }
        });
    }

    private static int deepScanNow(Context c, String root) throws Exception {
        load(c);
        String json = Engine.scanFolder(root, true);
        if (json == null) return -1;
        JSONArray files = new JSONObject(json).optJSONArray("files");
        if (files == null) return 0;
        SQLiteDatabase db = LibraryDb.get(c);
        int added = 0;
        long now = System.currentTimeMillis();
        db.beginTransaction();
        try {
            for (int i = 0; i < files.length(); i++) {
                JSONObject f = files.getJSONObject(i);
                String path = f.optString("path", null);
                if (path == null) continue;
                ContentValues v = tagValues(f.toString());
                v.put("read", 1);
                // known but not read yet: the scan just did it
                if (db.update("songs", v, "path = ? AND read = 0", new String[] {path}) > 0) continue;
                v.put("path", path);
                // an id above Android's range, stable for the path
                v.put("id", (1L << 34) | (path.hashCode() & 0xffffffffL));
                v.put("source", 1);
                v.put("added", now);
                if (db.insertWithOnConflict("songs", null, v, SQLiteDatabase.CONFLICT_IGNORE) != -1) added++;
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        reload(c);
        return added;
    }

    /** A file was deleted: forget it everywhere. Background thread. */
    static void removed(Context c, String path) {
        LibraryDb.get(c).delete("songs", "path = ?", new String[] {path});
        forgetCover(c, path);
        reload(c);
    }

    // ---------------------------------------------------------------- favourites and ratings

    static boolean isFavourite(Track t) { return t != null && favs.contains(key(t)); }

    static int rating(Track t) {
        Integer r = t == null ? null : ratings.get(key(t));
        return r == null ? 0 : r;
    }

    /** Any thread; the write happens in the background. */
    static void setFavourite(Context c, Track t, boolean on) {
        if (on) favs.add(key(t)); else favs.remove(key(t));
        saveMarks(c, key(t));
    }

    /** 0 clears the rating. */
    static void setRating(Context c, Track t, int stars) {
        if (stars > 0) ratings.put(key(t), Math.min(5, stars)); else ratings.remove(key(t));
        saveMarks(c, key(t));
    }

    private static void saveMarks(Context c, final String path) {
        final Context app = c.getApplicationContext();
        final int fav = favs.contains(path) ? 1 : 0;
        Integer r = ratings.get(path);
        final int rating = r == null ? 0 : r;
        LibraryDb.io.execute(new Runnable() {
            @Override public void run() {
                SQLiteDatabase db = LibraryDb.get(app);
                if (fav == 0 && rating == 0) {
                    db.delete("marks", "path = ?", new String[] {path});
                } else {
                    ContentValues v = new ContentValues();
                    v.put("path", path);
                    v.put("fav", fav);
                    v.put("rating", rating);
                    db.insertWithOnConflict("marks", null, v, SQLiteDatabase.CONFLICT_REPLACE);
                }
            }
        });
    }

    static List<Track> favourites() {
        List<Track> out = new ArrayList<>();
        for (Track t : snap.songs) if (favs.contains(key(t))) out.add(t);
        return out;
    }

    static List<Track> recentlyAdded(int limit) {
        List<Track> l = sortedSongs(SONG_ADDED);
        return l.size() > limit ? new ArrayList<>(l.subList(0, limit)) : l;
    }

    // ---------------------------------------------------------------- views

    static final Comparator<Track> BY_TITLE = new Comparator<Track>() {
        @Override public int compare(Track a, Track b) { return cmp(a.titleKey, b.titleKey, a.title, b.title); }
    };

    /** Disc, track number, then title: the order an album is meant to be heard in. */
    static final Comparator<Track> IN_ALBUM = new Comparator<Track>() {
        @Override public int compare(Track a, Track b) {
            if (a.discNo != b.discNo) return a.discNo - b.discNo;
            if (a.trackNo != b.trackNo) return a.trackNo - b.trackNo;
            return BY_TITLE.compare(a, b);
        }
    };

    private static int cmp(CollationKey a, CollationKey b, String sa, String sb) {
        if (a != null && b != null) return a.compareTo(b);
        return sa.compareToIgnoreCase(sb);
    }

    /** Empty values go last in name orders. */
    private static int cmpLast(CollationKey a, CollationKey b, String sa, String sb) {
        if (sa.isEmpty() != sb.isEmpty()) return sa.isEmpty() ? 1 : -1;
        return cmp(a, b, sa, sb);
    }

    static List<Track> sortedSongs(int mode) {
        List<Track> l = new ArrayList<>(snap.songs); // already by title
        switch (mode) {
            case SONG_ARTIST:
                Collections.sort(l, new Comparator<Track>() {
                    @Override public int compare(Track a, Track b) {
                        int r = cmpLast(a.artistKey, b.artistKey, a.artist, b.artist);
                        return r != 0 ? r : BY_TITLE.compare(a, b);
                    }
                });
                break;
            case SONG_ALBUM:
                sortByAlbum(l);
                break;
            case SONG_ADDED:
                Collections.sort(l, new Comparator<Track>() {
                    @Override public int compare(Track a, Track b) {
                        return a.addedMs == b.addedMs ? BY_TITLE.compare(a, b) : a.addedMs > b.addedMs ? -1 : 1;
                    }
                });
                break;
            case SONG_DURATION:
                Collections.sort(l, new Comparator<Track>() {
                    @Override public int compare(Track a, Track b) {
                        return a.durationMs == b.durationMs ? BY_TITLE.compare(a, b) : a.durationMs < b.durationMs ? -1 : 1;
                    }
                });
                break;
            default:
                break;
        }
        return l;
    }

    private static void sortByAlbum(List<Track> l) {
        Collections.sort(l, new Comparator<Track>() {
            @Override public int compare(Track a, Track b) {
                int r = cmpLast(a.albumKey, b.albumKey, a.album, b.album);
                if (r == 0 && a.albumId != b.albumId) r = a.albumId < b.albumId ? -1 : 1;
                return r != 0 ? r : IN_ALBUM.compare(a, b);
            }
        });
    }

    /**
     * Real albums (from tags), then one "Singles" entry for the songs without an album tag: a
     * folder of loose downloads is not an album and should not pose as one.
     */
    static List<Group> albums(Context c, int mode) {
        Map<Long, Group> m = new LinkedHashMap<>();
        Group singles = null;
        Collator coll = collator();
        for (Track t : snap.songs) {
            if (Cue.range(t) != null) continue; // CUE tracks come in as their sheet's album below
            if (t.album.isEmpty()) {
                if (singles == null) {
                    singles = new Group(c.getString(R.string.lib_singles), c.getString(R.string.lib_singles_sub));
                    singles.last = true;
                }
                singles.tracks.add(t);
                continue;
            }
            Group g = m.get(t.albumId);
            if (g == null) {
                m.put(t.albumId, g = new Group(t.album, null));
                g.key = coll.getCollationKey(t.album);
            }
            g.tracks.add(t);
        }
        List<Group> out = new ArrayList<>(m.values());
        for (Cue.Album a : cueAlbums) {
            if (a.tracks.isEmpty()) continue;
            Group g = new Group(a.title, a.performer);
            g.key = coll.getCollationKey(a.title);
            g.year = Cue.year(a.date);
            g.tracks.addAll(a.tracks);
            g.cue = true;
            out.add(g);
        }
        String various = c.getString(R.string.lib_various_artists);
        for (Group g : out) {
            if (g.cue) {
                // CUE tracks are already in sheet order; the performer is the album artist
                g.artist = g.sub == null ? "" : g.sub;
                continue;
            }
            Collections.sort(g.tracks, IN_ALBUM);
            String artist = null, albumArtist = null;
            boolean mixed = false;
            for (Track t : g.tracks) {
                if (albumArtist == null && !t.albumArtist.isEmpty()) albumArtist = t.albumArtist;
                if (artist == null) artist = t.artist;
                else if (!artist.equalsIgnoreCase(t.artist)) mixed = true;
                if (t.year > g.year) g.year = t.year;
            }
            g.artist = albumArtist != null ? albumArtist : mixed ? various : artist == null ? "" : artist;
            g.sub = g.artist;
        }
        sortGroups(out, mode, coll);
        if (singles != null) out.add(singles);
        return out;
    }

    static List<Group> artists(Context c, int mode) {
        Map<String, Group> m = new LinkedHashMap<>();
        Collator coll = collator();
        Group unknown = null;
        for (Track t : snap.songs) {
            Group g;
            if (t.artist.isEmpty()) {
                if (unknown == null) {
                    unknown = new Group(c.getString(R.string.lib_unknown_artist), null);
                    unknown.last = true;
                }
                g = unknown;
            } else {
                String k = t.artist.toLowerCase(Locale.ROOT);
                g = m.get(k);
                if (g == null) {
                    m.put(k, g = new Group(t.artist, null));
                    g.key = coll.getCollationKey(t.artist);
                }
            }
            g.tracks.add(t);
        }
        List<Group> out = new ArrayList<>(m.values());
        for (Group g : out) sortByAlbum(g.tracks);
        sortGroups(out, mode == GROUP_SIZE ? BY_SIZE : ALBUM_NAME, coll);
        if (unknown != null) out.add(unknown);
        return out;
    }

    static List<Group> folders(Context c, int mode) {
        Map<String, Group> m = new LinkedHashMap<>();
        Collator coll = collator();
        for (Track t : snap.songs) {
            String f = t.folder();
            Group g = m.get(f);
            if (g == null) {
                m.put(f, g = new Group(folderLabel(c, f), f));
                g.key = coll.getCollationKey(g.name);
            }
            g.tracks.add(t);
        }
        List<Group> out = new ArrayList<>(m.values());
        sortGroups(out, mode == GROUP_SIZE ? BY_SIZE : ALBUM_NAME, coll);
        return out;
    }

    /** A volume's top folder reads "SD card" rather than "1F23-1E3C". */
    static String folderLabel(Context c, String folder) {
        if (folder.equals(volumeRoot(folder + "/x"))) {
            return c.getString(folder.startsWith("/storage/emulated") ? R.string.lib_internal : R.string.lib_sd_card);
        }
        return folder.substring(folder.lastIndexOf('/') + 1);
    }

    private static void sortGroups(List<Group> l, final int mode, final Collator coll) {
        Collections.sort(l, new Comparator<Group>() {
            @Override public int compare(Group a, Group b) {
                int r = 0;
                if (mode == ALBUM_ARTIST) {
                    r = a.artist.isEmpty() != b.artist.isEmpty() ? (a.artist.isEmpty() ? 1 : -1) : coll.compare(a.artist, b.artist);
                } else if (mode == ALBUM_YEAR) {
                    r = b.year - a.year; // newest first, undated last
                } else if (mode == BY_SIZE) {
                    r = b.tracks.size() - a.tracks.size();
                }
                return r != 0 ? r : cmp(a.key, b.key, a.name, b.name);
            }
        });
    }

    // ---------------------------------------------------------------- search

    /** Lower case, Latin accents off (é = e), zero-width joiners off; Bengali/Hindi vowel signs kept. */
    static String norm(String s) {
        if (s == null || s.isEmpty()) return "";
        String d = Normalizer.normalize(s, Normalizer.Form.NFKD);
        StringBuilder b = new StringBuilder(d.length());
        for (int i = 0; i < d.length(); i++) {
            char ch = d.charAt(i);
            // only the general combining accents: Indic signs are part of the letter
            if (ch >= '̀' && ch <= 'ͯ') continue;
            if (ch == '‌' || ch == '‍') continue;
            b.append(ch);
        }
        return b.toString().toLowerCase(Locale.ROOT);
    }

    static final class Results {
        final List<Track> songs = new ArrayList<>();
        final List<Group> albums = new ArrayList<>();
        final List<Group> artists = new ArrayList<>();
    }

    private static Snap searchSnap;
    private static List<Group> searchAlbums, searchArtists;

    /** Every word of the query must appear somewhere. One background thread at a time. */
    static synchronized Results search(Context c, String query, int limit) {
        Results r = new Results();
        String[] words = norm(query).trim().split("\\s+");
        if (words.length == 0 || words[0].isEmpty()) return r;
        Snap s = snap;
        if (s != searchSnap) {
            searchSnap = s;
            searchAlbums = albums(c, ALBUM_NAME);
            searchArtists = artists(c, GROUP_NAME);
        }
        for (Track t : s.songs) {
            String h = t.searchText;
            if (h == null) t.searchText = h = norm(t.title + " " + t.artist + " " + t.album + " " + t.albumArtist);
            if (r.songs.size() < limit && matches(h, words)) r.songs.add(t);
        }
        for (Group g : searchAlbums) {
            if (!g.last && r.albums.size() < limit && matches(norm(g.name + " " + g.artist), words)) r.albums.add(g);
        }
        for (Group g : searchArtists) {
            if (!g.last && r.artists.size() < limit && matches(norm(g.name), words)) r.artists.add(g);
        }
        return r;
    }

    private static boolean matches(String hay, String[] words) {
        for (String w : words) if (!hay.contains(w)) return false;
        return true;
    }

    // ---------------------------------------------------------------- duplicates

    /**
     * Groups of songs that are probably the same recording: same title and artist (ignoring case
     * and accents), or the same file name once the video id, "(1)" and "copy" are gone — the
     * latter only when the lengths agree, so "01 Intro" of two albums is not a pair.
     */
    static List<List<Track>> duplicates() {
        List<Track> all = snap.songs;
        int n = all.size();
        int[] parent = new int[n];
        for (int i = 0; i < n; i++) parent[i] = i;
        Map<String, Integer> byTags = new HashMap<>(), byName = new HashMap<>();
        for (int i = 0; i < n; i++) {
            Track t = all.get(i);
            String k = norm(t.title).trim() + "\u0001" + norm(t.artist).trim();
            Integer j = byTags.get(k);
            if (j == null) byTags.put(k, i); else union(parent, i, j);

            // CUE tracks share their image's file name by design: compare them by tags only
            if (Cue.range(t) != null) continue;
            String f = fileKey(t.path);
            if (f.isEmpty()) continue;
            j = byName.get(f);
            if (j == null) byName.put(f, i);
            else if (sameLength(t, all.get(j))) union(parent, i, j);
        }
        Map<Integer, List<Track>> groups = new LinkedHashMap<>();
        for (int i = 0; i < n; i++) {
            int root = find(parent, i);
            List<Track> g = groups.get(root);
            if (g == null) groups.put(root, g = new ArrayList<>());
            g.add(all.get(i));
        }
        List<List<Track>> out = new ArrayList<>();
        for (List<Track> g : groups.values()) {
            if (g.size() < 2) continue;
            Collections.sort(g, new Comparator<Track>() {
                @Override public int compare(Track a, Track b) { return a.path.compareTo(b.path); }
            });
            out.add(g);
        }
        Collections.sort(out, new Comparator<List<Track>>() {
            @Override public int compare(List<Track> a, List<Track> b) { return BY_TITLE.compare(a.get(0), b.get(0)); }
        });
        return out;
    }

    private static boolean sameLength(Track a, Track b) {
        return a.durationMs <= 0 || b.durationMs <= 0 || Math.abs(a.durationMs - b.durationMs) < 3000;
    }

    private static String fileKey(String path) {
        String s = norm(Track.prettyName(path));
        s = s.replaceAll("(\\s*\\(\\d{1,2}\\)|\\s*-?\\s*copy)+$", "");
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            int type = Character.getType(ch);
            if (Character.isLetterOrDigit(ch) || type == Character.NON_SPACING_MARK
                    || type == Character.COMBINING_SPACING_MARK) b.append(ch);
        }
        return b.toString();
    }

    private static int find(int[] p, int i) {
        while (p[i] != i) i = p[i] = p[p[i]];
        return i;
    }

    private static void union(int[] p, int a, int b) { p[find(p, a)] = find(p, b); }

    // ---------------------------------------------------------------- helpers

    private static Collator collator() {
        Collator c = Collator.getInstance();
        c.setStrength(Collator.PRIMARY); // ignore case and accents when ordering
        return c;
    }

    /** The fast-scroll letter: A–Z for Latin (accents folded), "#" for digits and symbols, else the first letter. */
    static String letter(String s) {
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (Character.isDigit(ch)) return "#";
            if (!Character.isLetter(ch)) continue;
            String base = Normalizer.normalize(String.valueOf(ch), Normalizer.Form.NFD).substring(0, 1);
            return base.toUpperCase(Locale.ROOT);
        }
        return "#";
    }
}
