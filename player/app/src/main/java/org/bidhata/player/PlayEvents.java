package org.bidhata.player;

import android.content.Context;

/** One place the playback service reports listening to. Main thread. */
final class PlayEvents {
    private PlayEvents() { }

    static void started(Context c, Track t) {
        History.onTrackStarted(c, t);
        Scrobbler.onTrackStarted(c, t);
    }

    static void finished(Context c, Track t, long playedMs) {
        History.onTrackFinished(c, t, playedMs);
        Scrobbler.onTrackFinished(c, t, playedMs);
    }
}
