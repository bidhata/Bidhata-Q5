package org.bidhata.voice;

import android.app.ActivityManager;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.util.Log;

import com.k2fsa.sherpa.onnx.GeneratedAudio;
import com.k2fsa.sherpa.onnx.OfflineTts;
import com.k2fsa.sherpa.onnx.OfflineTtsConfig;
import com.k2fsa.sherpa.onnx.SampleCallback;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.locks.ReentrantLock;

/**
 * The loaded voice models, shared by the TTS service and the audiobook renderer (one process).
 *
 * Memory: a model costs 110–160 MB on the Q5 (1 GB RAM). Normally one is loaded; a second one is
 * kept only while Android reports plenty of free memory (see {@link #canHoldSecond}). Models are
 * dropped after {@link #IDLE_UNLOAD_MS} without use and when memory runs low.
 *
 * Threads: models load on their own thread (13–16 s each). generate() and every native release
 * run under one lock, so a model is never freed in the middle of a sentence and two sentences
 * never fight over the four cores.
 */
public final class Engine {
    private static final String TAG = "BidhataVoice";
    public static final long IDLE_UNLOAD_MS = 10 * 60 * 1000L;
    /** A voice that failed to load is not retried for this long. */
    private static final long RETRY_FAILED_MS = 60 * 1000L;
    /** Four threads: 1.9 vs 5.5 RTF with one thread on the Cortex-A7 (measured). */
    private static final int THREADS = 4;

    private static Engine sInstance;

    public static synchronized Engine get(Context c) {
        if (sInstance == null) sInstance = new Engine(c.getApplicationContext());
        return sInstance;
    }

    /** Asked between pieces of work: true once the caller no longer wants the result. */
    public interface Stop { boolean stopped(); }

    public static final class Loaded {
        public final Voice voice;
        final OfflineTts tts;
        /** The rate the model really produces (voice.json may be wrong). */
        public final int rate;
        Loaded(Voice v, OfflineTts t) { voice = v; tts = t; rate = t.sampleRate(); }
    }

    /** generate() found its voice gone (unloaded since await); the caller waits for it again. */
    public static final class NotLoadedException extends Exception {
        NotLoadedException(String id) { super("voice not loaded: " + id); }
    }

    private final Context app;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ReentrantLock gen = new ReentrantLock(true);
    private final ExecutorService loader = Executors.newSingleThreadExecutor(new ThreadFactory() {
        @Override public Thread newThread(final Runnable r) {
            Thread t = new Thread(new Runnable() {
                @Override public void run() {
                    Process.setThreadPriority(Process.THREAD_PRIORITY_DEFAULT);
                    r.run();
                }
            }, "voice-load");
            t.setDaemon(true);
            return t;
        }
    });

    // guarded by this
    private final LinkedHashMap<String, Loaded> loaded = new LinkedHashMap<String, Loaded>(4, 0.75f, true);
    private final Set<String> queued = new HashSet<String>();
    private final Map<String, Long> failedAt = new HashMap<String, Long>();
    private final Map<String, String> failedWhy = new HashMap<String, String>();
    private String loadingId;
    private int holds;
    private boolean unloadWhenFree;

    private final java.util.concurrent.atomic.AtomicInteger liveCount = new java.util.concurrent.atomic.AtomicInteger();
    private volatile long lastLive;
    private volatile long lastUse;

    private Engine(Context app) { this.app = app; }

    // --- loading ------------------------------------------------------------------------------

    /** Starts loading a voice in the background (no-op if it is loaded, loading or queued). */
    public void preload(final Voice v) {
        if (v == null) return;
        synchronized (this) {
            if (loaded.containsKey(v.id) || queued.contains(v.id)) return;
            Long f = failedAt.get(v.id);
            if (f != null && SystemClock.elapsedRealtime() - f < RETRY_FAILED_MS) return;
            failedAt.remove(v.id);
            queued.add(v.id);
        }
        loader.execute(new Runnable() {
            @Override public void run() { load(v); }
        });
    }

    private void load(Voice v) {
        synchronized (this) {
            if (loaded.containsKey(v.id)) { queued.remove(v.id); notifyAll(); return; }
            loadingId = v.id;
        }
        long t0 = SystemClock.elapsedRealtime();
        try {
            // make room first; under the generation lock so nothing is freed mid-sentence
            boolean two = canHoldSecond(v);
            gen.lock();
            try {
                synchronized (this) {
                    int keep = two ? 1 : 0;
                    Iterator<Loaded> it = loaded.values().iterator();   // eldest first
                    while (loaded.size() > keep && it.hasNext()) {
                        Loaded old = it.next();
                        it.remove();
                        old.tts.release();
                        Log.i(TAG, "unloaded " + old.voice.id + " to make room for " + v.id);
                    }
                }
            } finally {
                gen.unlock();
            }
            OfflineTts tts = new OfflineTts(config(v));
            Loaded l = new Loaded(v, tts);
            synchronized (this) {
                loaded.put(v.id, l);
                failedAt.remove(v.id);
                failedWhy.remove(v.id);
            }
            Prefs.setLastVoice(app, v.id);
            Log.i(TAG, "loaded " + v.id + " in " + (SystemClock.elapsedRealtime() - t0) + " ms, "
                    + l.rate + " Hz, " + tts.numSpeakers() + " speakers");
        } catch (Throwable t) {
            Log.e(TAG, "cannot load voice " + v.id, t);
            synchronized (this) {
                failedAt.put(v.id, SystemClock.elapsedRealtime());
                failedWhy.put(v.id, String.valueOf(t.getMessage()));
            }
        } finally {
            synchronized (this) {
                loadingId = null;
                queued.remove(v.id);
                notifyAll();
            }
            touch();
        }
    }

    static OfflineTtsConfig config(Voice v) {
        OfflineTtsConfig c = new OfflineTtsConfig();
        c.model.vits.model = v.model.getAbsolutePath();
        c.model.vits.tokens = v.tokens.getAbsolutePath();
        c.model.vits.dataDir = v.espeak.isDirectory() ? v.espeak.getAbsolutePath() : "";
        c.model.vits.lexicon = "";
        c.model.numThreads = THREADS;
        c.model.debug = false;
        c.model.provider = "cpu";
        c.maxNumSentences = 1;
        return c;
    }

    /**
     * Whether a second model may stay next to the one loaded. Only when nothing is loaded yet or
     * Android reports the new model's size (x1.6, the measured ratio) plus 150 MB above its
     * low-memory line. On the Q5 with a reader open this is normally false, so mixed-language
     * text is read with one voice (see Planner).
     */
    public boolean canHoldSecond(Voice v) {
        synchronized (this) {
            if (loaded.isEmpty() || loaded.containsKey(v.id)) return true;
            if (loaded.size() >= 2) return false;
        }
        ActivityManager am = (ActivityManager) app.getSystemService(Context.ACTIVITY_SERVICE);
        ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
        am.getMemoryInfo(mi);
        long need = (long) (v.model.length() * 1.6) + (150L << 20);
        return !mi.lowMemory && mi.availMem - need > mi.threshold;
    }

    /** Waits until the voice is ready. Null if stop said so; throws if it cannot be loaded. */
    public Loaded await(Voice v, Stop stop) throws Exception {
        preload(v);
        synchronized (this) {
            while (true) {
                Loaded l = loaded.get(v.id);
                if (l != null) return l;
                if (!queued.contains(v.id)) {
                    String why = failedWhy.get(v.id);
                    throw new IllegalStateException("voice " + v.id + " failed to load: " + why);
                }
                if (stop.stopped()) return null;
                wait(100);
            }
        }
    }

    public synchronized boolean isLoaded(String id) { return loaded.containsKey(id); }
    public synchronized boolean isLoading() { return loadingId != null || !queued.isEmpty(); }
    public synchronized boolean isEmpty() { return loaded.isEmpty() && queued.isEmpty(); }

    /** The most recently used loaded voice, or null. */
    public synchronized Voice current() {
        Voice last = null;
        for (Loaded l : loaded.values()) last = l.voice;   // access order: last is newest
        return last;
    }

    public synchronized String failure(String id) { return failedWhy.get(id); }

    // --- synthesis ----------------------------------------------------------------------------

    /**
     * Renders one piece. Null if stop asked to abort (sherpa checks between its own sentences, so
     * a short piece usually runs to the end). Blocks while another piece is being rendered.
     */
    public short[] generate(Voice v, int sid, float speed, String text, final Stop stop) throws NotLoadedException {
        gen.lock();
        try {
            Loaded l;
            synchronized (this) { l = loaded.get(v.id); }
            if (l == null) throw new NotLoadedException(v.id);
            final boolean[] aborted = {false};
            GeneratedAudio a = l.tts.generate(text, sid, speed, new SampleCallback() {
                @Override public Integer invoke(float[] samples) {
                    if (stop != null && stop.stopped()) { aborted[0] = true; return 0; }
                    return 1;
                }
            });
            lastUse = SystemClock.elapsedRealtime();
            if (aborted[0] || a == null || a.samples == null) return null;
            short[] pcm = Pcm.toShorts(a.samples);
            return l.rate == v.sampleRate ? pcm : Pcm.resample(pcm, l.rate, v.sampleRate);
        } finally {
            gen.unlock();
            touch();
            if (unloadWhenFree) unloadAll();
        }
    }

    public boolean usedWithin(long ms) { return SystemClock.elapsedRealtime() - lastUse < ms; }

    // --- who is using it ----------------------------------------------------------------------

    /** The live TTS service marks its requests so the audiobook renderer can step aside. */
    public void liveBegin() { liveCount.incrementAndGet(); lastLive = SystemClock.elapsedRealtime(); }
    public void liveEnd() { liveCount.decrementAndGet(); lastLive = SystemClock.elapsedRealtime(); }
    /** True while a request from a reader is being served. */
    public boolean liveNow() { return liveCount.get() > 0; }
    /** True while a reader is speaking or has spoken in the last ms milliseconds. */
    public boolean liveWithin(long ms) { return liveCount.get() > 0 || SystemClock.elapsedRealtime() - lastLive < ms; }

    /** Keeps the models from the idle unload (audiobook rendering). */
    public synchronized void hold() { holds++; }
    public synchronized void unhold() { holds--; touch(); }

    // --- unloading ----------------------------------------------------------------------------

    private final Runnable idle = new Runnable() {
        @Override public void run() {
            synchronized (Engine.this) {
                if (holds > 0 || loaded.isEmpty()) return;
            }
            if (SystemClock.elapsedRealtime() - lastUse < IDLE_UNLOAD_MS - 1000) { touch(); return; }
            Log.i(TAG, "idle: unloading voices");
            unloadAll();
        }
    };

    private void touch() {
        lastUse = Math.max(lastUse, SystemClock.elapsedRealtime());
        main.removeCallbacks(idle);
        main.postDelayed(idle, IDLE_UNLOAD_MS);
    }

    /** Frees every model, now if no sentence is being rendered, else right after it. */
    public void unloadAll() {
        if (!gen.tryLock()) { unloadWhenFree = true; return; }
        try {
            unloadWhenFree = false;
            ArrayList<Loaded> gone;
            synchronized (this) {
                if (holds > 0) return;
                gone = new ArrayList<Loaded>(loaded.values());
                loaded.clear();
            }
            for (Loaded l : gone) l.tts.release();
        } finally {
            gen.unlock();
        }
    }

    /** Drops the older of two models (memory getting tight). */
    public void trim() {
        if (!gen.tryLock()) return;
        try {
            synchronized (this) {
                if (loaded.size() < 2) return;
                Iterator<Loaded> it = loaded.values().iterator();
                Loaded old = it.next();
                it.remove();
                old.tts.release();
            }
        } finally {
            gen.unlock();
        }
    }

    /** Frees one voice (before its folder is deleted). */
    public void unload(String id) {
        gen.lock();
        try {
            Loaded l;
            synchronized (this) { l = loaded.remove(id); }
            if (l != null) l.tts.release();
        } finally {
            gen.unlock();
        }
    }
}
