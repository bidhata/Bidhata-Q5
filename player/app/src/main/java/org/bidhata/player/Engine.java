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

    // ---- DSP (engine/bidhata-audio/src/extra.rs) ----
    /** types: 0 peaking, 1 low shelf, 2 high shelf, 3 low pass, 4 high pass, 5 band pass, 6 notch */
    static native String setEqualizer(boolean enabled, float preampDb, int[] types, float[] freqsHz, float[] gainsDb, float[] qs);
    /** 0 off, 1 default, 2 strong, 3 easy (BS2B) */
    static native String setCrossfeed(int level);
    static native String setCrossfade(boolean enabled, float seconds);
    /** 0 equal power, 1 linear, 2 square root, 3 S-curve */
    static native String setCrossfadeCurve(int curve);
    /** ReplayGain for the playing track (dB); setReplayGainNext is applied to the next, gapless track */
    static native String setReplayGain(float db);
    static native String setReplayGainNext(float db);
    static native String setCompressor(boolean enabled, float thresholdDb, float ratio, float attackMs, float releaseMs, float makeupDb);
    static native String setLimiter(boolean enabled, float inputGainDb, float ceilingDb, float releaseMs);
    /** 0.5 .. 2.0, pitch follows speed */
    static native String setSpeed(float speed);
    static native String set432Hz(boolean on);
    /** -12 .. 12 semitones, tempo kept; heavy on this CPU */
    static native String setPitch(float semitones);

    // ---- CUE: part of a file; end < 0 = to the end ----
    static native String playRange(String path, double startSec, double endSec);
    static native String queueNextRange(String path, double startSec, double endSec);

    // ---- tags, covers, lyrics (call off the main thread) ----
    /** JSON: path,title,artist,album,durationMs,format,lastModified,bitDepth,sampleRate,bitrate,track,
     *  trackTotal,disc,discTotal,genre,year,fileSize,rgTrackGain,rgTrackPeak,rgAlbumGain,rgAlbumPeak; or null */
    static native String fileMetadata(String path);
    /** Deep scan: {"files":[fileMetadata...],"deleted":[...],"total":n}. Slow. */
    static native String scanFolder(String root, boolean filterNonMusic);
    /** Embedded cover bytes (JPEG/PNG) or null */
    static native byte[] embeddedCover(String path);
    /** JSON tags (title, artist, album, album_artist, genre, year, track_number, disc_number, date,
     *  copyright, label, comment) or {"error": "..."} */
    static native String readTags(String path);
    /** fieldsJson: same keys as readTags (subset); null = ok, else the error */
    static native String writeTags(String path, String fieldsJson);
    /** {trackGain, trackPeak, albumGain, albumPeak}, NaN where missing; null if unreadable */
    static native double[] readReplayGain(String path);
    /** NaN = leave out; null = ok */
    static native String writeReplayGain(String path, double[] values);
    /** Embedded lyrics text (plain or LRC) or null */
    static native String embeddedLyrics(String path);

    // ---- analysis and visualizer ----
    /** Full decode: {"lufs","truePeakDb","dr","lra","clipping","peaks":[...]} or null. Slow. */
    static native String analyze(String path, int peakBuckets);
    /** Turn the spectrum tap on only while a visualizer is visible */
    static native boolean visualizerActive(boolean on);
    /** Latest bars 0..1 or null */
    static native float[] visualizerBars();
}
