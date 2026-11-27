package org.bidhata.player;

import android.content.Context;

/** Owned by the Tools feature (Last.fm / ListenBrainz). Called on the main thread; never block. */
final class Scrobbler {
    private Scrobbler() { }
    static void onTrackStarted(Context c, Track t) { }
    static void onTrackFinished(Context c, Track t, long playedMs) { }
}
