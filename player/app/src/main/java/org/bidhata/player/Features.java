package org.bidhata.player;

/** Rows of the "More" screen. Each feature adds its own line: {title string, Activity class}. */
final class Features {
    private Features() { }

    static final Object[][] ENTRIES = {
        // { R.string.x, XActivity.class },
        { R.string.queue_title, QueueActivity.class },
        { R.string.queue_playlists, PlaylistsActivity.class },
        { R.string.queue_playback, PlaybackSettingsActivity.class },
    };
}
