package org.bidhata.player;

import android.content.Context;

/** Owned by the Library feature (play counts, recently played). Called on the main thread. */
final class History {
    private History() { }
    static void onTrackStarted(Context c, Track t) { }
    /** playedMs: how long it actually played (for "counts as a play" rules) */
    static void onTrackFinished(Context c, Track t, long playedMs) { }
}
