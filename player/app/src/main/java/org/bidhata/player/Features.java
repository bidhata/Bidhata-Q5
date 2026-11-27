package org.bidhata.player;

/** Rows of the "More" screen. Each feature adds its own line: {title string, Activity class}. */
final class Features {
    private Features() { }

    static final Object[][] ENTRIES = {
        // { R.string.x, XActivity.class },
        { R.string.sound_title, SoundActivity.class },
    };
}
