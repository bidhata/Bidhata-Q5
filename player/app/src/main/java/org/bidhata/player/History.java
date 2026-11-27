package org.bidhata.player;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;

import java.util.ArrayList;
import java.util.List;

/**
 * Plays, for "Recently played" and "Most played". A song counts once it has been heard for half
 * its length or four minutes, whichever comes first (Last.fm's rule), so skipping through a
 * playlist does not pile up plays.
 */
final class History {
    private History() { }

    /** Main thread. Nothing to record yet: a play only counts when it ends. */
    static void onTrackStarted(Context c, Track t) { }

    /** Main thread. playedMs: how long it actually played. */
    static void onTrackFinished(Context c, final Track t, final long playedMs) {
        if (t == null || !counts(t.durationMs, playedMs)) return;
        final Context app = c.getApplicationContext();
        final long now = System.currentTimeMillis();
        LibraryDb.io.execute(new Runnable() {
            @Override public void run() {
                ContentValues v = new ContentValues();
                v.put("path", Library.key(t));
                v.put("time", now);
                v.put("listened_ms", playedMs);
                LibraryDb.get(app).insert("plays", null, v);
            }
        });
    }

    static boolean counts(long durationMs, long playedMs) {
        // length unknown: half a minute is a fair "really listened"
        long need = durationMs > 0 ? Math.min(durationMs / 2, 4 * 60_000L) : 30_000L;
        return playedMs >= need;
    }

    /** Last played first, each song once. Background thread. */
    static List<Track> recentlyPlayed(Context c, int limit) {
        return query(c, "SELECT path, MAX(time) AS t FROM plays GROUP BY path ORDER BY t DESC LIMIT " + limit);
    }

    /** Most plays first. Background thread. */
    static List<Track> mostPlayed(Context c, int limit) {
        return query(c, "SELECT path, COUNT(*) AS n, MAX(time) AS t FROM plays GROUP BY path"
                + " ORDER BY n DESC, t DESC LIMIT " + limit);
    }

    /** How often a song was played. Background thread. */
    static int playCount(Context c, Track t) {
        Cursor cur = LibraryDb.get(c).rawQuery("SELECT COUNT(*) FROM plays WHERE path = ?", new String[] {Library.key(t)});
        try {
            return cur.moveToFirst() ? cur.getInt(0) : 0;
        } finally {
            cur.close();
        }
    }

    private static List<Track> query(Context c, String sql) {
        Library.load(c);
        List<Track> out = new ArrayList<>();
        Cursor cur = LibraryDb.get(c).rawQuery(sql, null);
        try {
            while (cur.moveToNext()) {
                Track t = Library.byPath(cur.getString(0)); // deleted songs simply drop out
                if (t != null) out.add(t);
            }
        } finally {
            cur.close();
        }
        return out;
    }
}
