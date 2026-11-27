package org.bidhata.player;

import android.content.Context;

/** Flick's Rust audio engine (libbidhata_audio.so). Methods returning String give null on success. */
final class Engine {
    static {
        System.loadLibrary("c++_shared");
        System.loadLibrary("bidhata_audio");
    }

    private Engine() { }

    static native boolean nativeInit(Context appContext);
    static native String play(String path);
    static native String queueNext(String path);
    static native String pause();
    static native String resume();
    static native String stop();
    static native String seek(double seconds);
    static native String setVolume(float volume);
    static native String state();
    /** {position, duration (-1 unknown), buffer level} or null */
    static native double[] progress();
    /** tab-separated: "state <s>", "ended <path>", "next_ready <path>", "crossfade <from> <to>", "error <msg>"; null when none */
    static native String pollEvent();
}
