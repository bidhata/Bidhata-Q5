package com.k2fsa.sherpa.onnx;

/**
 * Java twin of sherpa-onnx's Kotlin OfflineTts (v1.13.8), files only (no AssetManager: voices
 * live on storage). Native names and parameter order match jni/offline-tts.cc.
 *
 * Not thread-safe: the caller serialises generate() and release(). There is deliberately no
 * finalizer, so the native object is only ever freed by an explicit release() under that lock.
 */
public final class OfflineTts {
    private static boolean loaded;

    /** Loads the native libraries. libonnxruntime first: Android 6's linker does not find it on its own. */
    public static synchronized void loadLibraries() {
        if (loaded) return;
        System.loadLibrary("onnxruntime");
        System.loadLibrary("sherpa-onnx-jni");
        loaded = true;
    }

    private long ptr;

    /** Loads the model (seconds on the Q5). Throws if the library rejected the config. */
    public OfflineTts(OfflineTtsConfig config) {
        loadLibraries();
        ptr = newFromFile(config);
        if (ptr == 0) throw new IllegalArgumentException("sherpa-onnx rejected the voice config");
    }

    public int sampleRate() { return getSampleRate(ptr); }

    public int numSpeakers() { return getNumSpeakers(ptr); }

    /** Generates the whole text; callback (may be null) sees each piece and can abort with 0. */
    public GeneratedAudio generate(String text, int sid, float speed, SampleCallback callback) {
        if (ptr == 0) throw new IllegalStateException("released");
        return generateWithCallbackImpl(ptr, text, sid, speed, callback);
    }

    public void release() {
        if (ptr != 0) {
            delete(ptr);
            ptr = 0;
        }
    }

    private native long newFromFile(OfflineTtsConfig config);
    private native void delete(long ptr);
    private native int getSampleRate(long ptr);
    private native int getNumSpeakers(long ptr);
    private native GeneratedAudio generateWithCallbackImpl(long ptr, String text, int sid, float speed,
                                                           SampleCallback callback);
}
