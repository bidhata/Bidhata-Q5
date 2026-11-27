package org.bidhata.player;

import android.content.Context;

/** Owned by the Sound feature. The playback service calls these; keep them fast. */
final class SoundSettings {
    private SoundSettings() { }

    /** Engine thread, once after the engine started: push every saved DSP setting to the engine. */
    static void applyAll(Context c) { }

    /** ReplayGain (dB) to apply to this track, 0 when off or unknown. Engine thread; may read tags. */
    static float gainFor(Context c, Track t) { return 0f; }
}
