package org.bidhata.player;

import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The library's own database: what Android and the files' tags say about each song (so the slow
 * tag reading happens once per file), plus favourites, ratings and plays, which must survive a
 * rescan. Opened lazily; never touch it from the main thread.
 *
 * songs: raw values from both sources (m_* from Android, t_* from the file's tags); Library
 *        decides which to show, so changing that rule never needs a rescan.
 */
final class LibraryDb extends SQLiteOpenHelper {

    private static LibraryDb instance;

    /** Small writes from the main thread (a play, a heart) go here, in order. */
    static final ExecutorService io = Executors.newSingleThreadExecutor();

    private LibraryDb(Context c) { super(c, "library.db", null, 1); }

    static synchronized SQLiteDatabase get(Context c) {
        if (instance == null) instance = new LibraryDb(c.getApplicationContext());
        return instance.getWritableDatabase();
    }

    @Override
    public void onConfigure(SQLiteDatabase db) {
        // reads (the list) keep going while the tag reader writes
        db.enableWriteAheadLogging();
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE songs ("
                + "path TEXT PRIMARY KEY,"
                + "id INTEGER NOT NULL,"           // Android's _id, or a made-up one for deep-scan finds
                + "source INTEGER NOT NULL,"       // 0 Android's media database, 1 deep scan
                + "ms_album_id INTEGER, ms_modified INTEGER, added INTEGER,"
                + "m_title TEXT, m_artist TEXT, m_album TEXT, m_album_artist TEXT,"
                + "m_year INTEGER, m_track INTEGER, m_duration INTEGER,"
                + "read INTEGER NOT NULL DEFAULT 0," // 1 once the file's tags were read
                + "t_title TEXT, t_artist TEXT, t_album TEXT, t_genre TEXT,"
                + "t_year INTEGER, t_track INTEGER, t_disc INTEGER, t_duration INTEGER,"
                + "format TEXT, bit_depth INTEGER, sample_rate INTEGER, bitrate INTEGER,"
                + "size INTEGER, modified INTEGER,"
                + "rg_track_gain REAL, rg_track_peak REAL, rg_album_gain REAL, rg_album_peak REAL)");
        db.execSQL("CREATE INDEX songs_unread ON songs(read)");
        // keyed by path, not by song row, so a song that disappears for a while keeps its heart
        db.execSQL("CREATE TABLE marks (path TEXT PRIMARY KEY, fav INTEGER NOT NULL DEFAULT 0,"
                + " rating INTEGER NOT NULL DEFAULT 0)");
        db.execSQL("CREATE TABLE plays (path TEXT NOT NULL, time INTEGER NOT NULL, listened_ms INTEGER NOT NULL)");
        db.execSQL("CREATE INDEX plays_path ON plays(path)");
        db.execSQL("CREATE INDEX plays_time ON plays(time)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int from, int to) { }
}
