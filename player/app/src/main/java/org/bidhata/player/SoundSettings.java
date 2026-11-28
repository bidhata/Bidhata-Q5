package org.bidhata.player;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;
import android.util.LruCache;

import java.io.File;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Owned by the Sound feature: the only place that sends sound settings to the engine.
 * The playback service calls applyAll/afterPlay/gainFor on its engine thread; the Sound screens
 * call push*() on the main thread, which hands the work to a small executor of our own
 * (the engine API is thread-safe) so dragging a slider never blocks the UI.
 */
final class SoundSettings {
    private SoundSettings() { }

    // ---- keys and defaults (everything off / neutral when unset) ----
    static final String CROSSFEED = "sound.crossfeed";            // 0 off, 1 default, 2 strong, 3 easy
    static final String XF_ON = "sound.xf.on";
    static final String XF_SECS = "sound.xf.secs";
    static final String XF_CURVE = "sound.xf.curve";               // 0 equal power, 1 linear, 2 sqrt, 3 S
    static final String RG_MODE = "sound.rg.mode";                 // 0 off, 1 track, 2 album
    static final String RG_PREAMP = "sound.rg.preamp";
    static final String RG_NOCLIP = "sound.rg.noclip";
    static final String RG_UNTAGGED = "sound.rg.untagged";
    static final String LIM_ON = "sound.lim.on";
    static final String LIM_CEILING = "sound.lim.ceiling";
    static final String LIM_RELEASE = "sound.lim.release";
    static final String COMP_ON = "sound.comp.on";
    static final String COMP_THRESHOLD = "sound.comp.threshold";
    static final String COMP_RATIO = "sound.comp.ratio";
    static final String COMP_ATTACK = "sound.comp.attack";
    static final String COMP_RELEASE = "sound.comp.release";
    static final String COMP_MAKEUP = "sound.comp.makeup";
    static final String SPEED = "sound.speed";
    static final String TUNE_432 = "sound.432";
    static final String PITCH = "sound.pitch";

    static final float DEF_XF_SECS = 3f;
    static final float DEF_LIM_CEILING = -1f, DEF_LIM_RELEASE = 80f;
    static final float DEF_COMP_THRESHOLD = -18f, DEF_COMP_RATIO = 3f, DEF_COMP_ATTACK = 12f,
            DEF_COMP_RELEASE = 140f, DEF_COMP_MAKEUP = 0f;

    /** Sections the screens push separately. */
    static final int EQ = 0, CROSSFEED_S = 1, CROSSFADE = 2, DYNAMICS = 3, SPEED_S = 4, REPLAYGAIN = 5;

    // ---- the engine thread's entry points ----

    /** Engine thread, once after the engine started: push every saved setting. */
    static void applyAll(Context c) {
        try {
            applyEq(c, null);
            applyCrossfeed(c);
            applyCrossfade(c);
            applyDynamics(c);
            applySpeed(c);
        } catch (Throwable e) {
            Log.w(PlaybackService.TAG, "sound apply " + e);
        }
    }

    /**
     * Engine thread, right after a play(). The engine builds a new output (and forgets limiter,
     * compressor, speed, pitch and ReplayGain) whenever the sample rate or output path changes,
     * so everything is sent again for the new song.
     */
    static void afterPlay(Context c, Track t) {
        applyAll(c);
        try {
            check("replaygain", Engine.setReplayGain(gainFor(c, t)));
        } catch (Throwable e) {
            Log.w(PlaybackService.TAG, "sound replaygain " + e);
        }
    }

    /** ReplayGain (dB) for this track; exactly 0 when off, so the engine can stay bit-perfect. */
    static float gainFor(Context c, Track t) {
        try {
            SharedPreferences p = Prefs.get(c);
            int mode = p.getInt(RG_MODE, 0);
            if (mode == 0 || t == null || t.path == null) return 0f;
            double[] rg = replayGain(t.path);
            double gain = rg[1], peak = rg[2];
            if (mode == 2 && finite(rg[3])) {
                gain = rg[3];
                if (finite(rg[4])) peak = rg[4];
            }
            double total;
            if (finite(gain)) {
                total = gain + f(p, RG_PREAMP, 0f);
            } else {
                total = f(p, RG_UNTAGGED, 0f);
                peak = Double.NaN;
            }
            if (p.getBoolean(RG_NOCLIP, true) && finite(peak) && peak > 0) {
                total = Math.min(total, -20 * Math.log10(peak));
            }
            if (!finite(total)) return 0f;
            return (float) Math.max(-30, Math.min(20, total));
        } catch (Throwable e) {
            Log.w(PlaybackService.TAG, "replaygain " + e);
            return 0f;
        }
    }

    // ---- tag cache: gainFor runs for every song (and the gapless next one) ----

    // {lastModified, trackGain, trackPeak, albumGain, albumPeak}
    private static final LruCache<String, double[]> RG_CACHE = new LruCache<>(400);

    private static double[] replayGain(String path) {
        long mod = new File(path).lastModified();
        double[] v = RG_CACHE.get(path);
        // the tag editor and the ReplayGain scanner rewrite files: a new mtime means new tags
        if (v != null && v[0] == mod) return v;
        double[] r = null;
        try { r = Engine.readReplayGain(path); } catch (Throwable ignored) { }
        v = new double[] { mod, Double.NaN, Double.NaN, Double.NaN, Double.NaN };
        if (r != null) for (int i = 0; i < 4 && i < r.length; i++) v[i + 1] = r[i];
        RG_CACHE.put(path, v);
        return v;
    }

    private static boolean finite(double d) { return !Double.isNaN(d) && !Double.isInfinite(d); }

    // ---- one setting group each; they read the saved values when they run ----

    /**
     * spec: what the EQ screen holds right now (while dragging), else the saved EQ. With the
     * system-wide EQ (SoundSystemEq) the engine's own EQ stays off, so music is equalised once.
     */
    static void applyEq(Context c, SoundEq.Spec spec) {
        if (spec == null) {
            spec = withBass(c, SoundEq.load(c).spec());
            SoundSystemEq.sendSavedOnce(c, spec);
        }
        if (SoundSystemEq.active(c)) spec = SoundEq.OFF;
        check("eq", Engine.setEqualizer(spec.enabled, spec.preamp, spec.types, spec.freqs, spec.gains, spec.qs));
    }

    /** The system EQ came or went: the engine EQ takes over (or lets go of) this curve. */
    static void reapplyEngineEq(Context c, SoundEq.Spec spec) {
        if (!engineUp()) return;
        EQ_SPEC.compareAndSet(null, spec); // a newer curve already queued wins
        push(c, EQ);
    }

    static void applyCrossfeed(Context c) {
        check("crossfeed", Engine.setCrossfeed(Math.max(0, Math.min(3, Prefs.get(c).getInt(CROSSFEED, 0)))));
    }

    static void applyCrossfade(Context c) {
        SharedPreferences p = Prefs.get(c);
        check("crossfade curve", Engine.setCrossfadeCurve(p.getInt(XF_CURVE, 0)));
        check("crossfade", Engine.setCrossfade(p.getBoolean(XF_ON, false), f(p, XF_SECS, DEF_XF_SECS)));
    }

    static void applyDynamics(Context c) {
        SharedPreferences p = Prefs.get(c);
        check("compressor", Engine.setCompressor(p.getBoolean(COMP_ON, false),
                f(p, COMP_THRESHOLD, DEF_COMP_THRESHOLD), f(p, COMP_RATIO, DEF_COMP_RATIO),
                f(p, COMP_ATTACK, DEF_COMP_ATTACK), f(p, COMP_RELEASE, DEF_COMP_RELEASE), f(p, COMP_MAKEUP, DEF_COMP_MAKEUP)));
        check("limiter", Engine.setLimiter(p.getBoolean(LIM_ON, false), 0f,
                f(p, LIM_CEILING, DEF_LIM_CEILING), f(p, LIM_RELEASE, DEF_LIM_RELEASE)));
    }

    static void applySpeed(Context c) {
        SharedPreferences p = Prefs.get(c);
        check("speed", Engine.setSpeed(Math.max(0.5f, Math.min(2f, f(p, SPEED, 1f)))));
        Engine.set432Hz(p.getBoolean(TUNE_432, false));
        check("pitch", Engine.setPitch(Math.max(-12f, Math.min(12f, f(p, PITCH, 0f)))));
    }

    /** Errors are expected before the first song (no output yet); they only go to the log. */
    private static void check(String what, String err) {
        if (err != null) Log.d(PlaybackService.TAG, "sound " + what + ": " + err);
    }

    // ---- live values while a slider is held (saved on release) ----

    private static final ConcurrentHashMap<String, Float> LIVE = new ConcurrentHashMap<>();

    static float f(SharedPreferences p, String key, float def) {
        Float v = LIVE.get(key);
        return v != null ? v : p.getFloat(key, def);
    }

    /** While dragging: the engine hears the value; the settings file is written once, on release. */
    static void setLive(String key, float v) { LIVE.put(key, v); }

    static void commit(Context c, String key, float v) {
        Prefs.get(c).edit().putFloat(key, v).apply();
        LIVE.remove(key);
    }

    // ---- pushes from the screens (main thread) ----

    private static final ExecutorService EXEC = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "sound");
        t.setDaemon(true);
        return t;
    });

    private static final AtomicBoolean[] QUEUED = {
        new AtomicBoolean(), new AtomicBoolean(), new AtomicBoolean(),
        new AtomicBoolean(), new AtomicBoolean(), new AtomicBoolean(),
    };
    private static final AtomicReference<SoundEq.Spec> EQ_SPEC = new AtomicReference<>();

    /** Without the service there is no engine yet; it reads everything when it starts. */
    private static boolean engineUp() { return PlaybackService.get() != null; }

    /** Send one section again. Calls arriving while one is queued collapse into it. */
    static void push(Context c, final int section) {
        PlaybackService s = PlaybackService.get(); // once: it may stop between two lookups
        if (s == null) return;
        final Context app = c.getApplicationContext();
        Track cur = null;
        if (section == REPLAYGAIN) {
            cur = s.current();
            if (cur == null) return;
        }
        final Track t = cur;
        if (!QUEUED[section].compareAndSet(false, true)) return;
        EXEC.execute(() -> {
            QUEUED[section].set(false);
            try {
                switch (section) {
                    case EQ: {
                        // a task queued earlier may already have sent the newest curve
                        SoundEq.Spec spec = EQ_SPEC.getAndSet(null);
                        if (spec != null) applyEq(app, spec);
                        break;
                    }
                    case CROSSFEED_S: applyCrossfeed(app); break;
                    case CROSSFADE: applyCrossfade(app); break;
                    case DYNAMICS: applyDynamics(app); break;
                    case SPEED_S: applySpeed(app); break;
                    // the playing song only: an already-queued gapless song keeps its old gain
                    case REPLAYGAIN: check("replaygain", Engine.setReplayGain(gainFor(app, t))); break;
                    default: break;
                }
            } catch (Throwable e) {
                Log.w(PlaybackService.TAG, "sound push " + e);
            }
        });
    }

    /**
     * The EQ as the screen holds it (main thread). Only the newest one reaches the engine; the
     * system-wide EQ gets it too, also while the player isn't playing (other apps hear it).
     */
    static void pushEq(Context c, SoundEq eq) {
        SoundEq.Spec spec = withBass(c, eq.spec());
        SoundSystemEq.send(c, spec);
        if (!engineUp()) return;
        EQ_SPEC.set(spec);
        push(c, EQ);
    }

    // ---- bass boost: a low shelf on top of whatever EQ is active ----

    static final String BASS_DB = "sound.bass.db";
    static final String BASS_FREQ = "sound.bass.freq";   // index into BASS_FREQS
    static final float[] BASS_FREQS = { 60f, 80f, 100f, 150f };
    static final float BASS_MAX = 12f;

    /**
     * Adds the bass shelf to the EQ curve. The preamp drops by exactly what the shelf adds to the
     * curve's highest point, so heavy bass never clips (turn the volume up instead).
     */
    static SoundEq.Spec withBass(Context c, SoundEq.Spec s) {
        SharedPreferences p = Prefs.get(c);
        float db = Math.max(0f, Math.min(BASS_MAX, f(p, BASS_DB, 0f)));
        if (db < 0.25f) return s;
        int fi = Math.max(0, Math.min(BASS_FREQS.length - 1, p.getInt(BASS_FREQ, 0)));
        java.util.ArrayList<SoundBand> eq = new java.util.ArrayList<>();
        if (s.enabled) {
            for (int i = 0; i < s.types.length; i++) eq.add(new SoundBand(s.types[i], s.freqs[i], s.gains[i], s.qs[i]));
        }
        java.util.ArrayList<SoundBand> all = new java.util.ArrayList<>(eq);
        all.add(new SoundBand(SoundBand.LOW_SHELF, BASS_FREQS[fi], db, 0.707f));
        float extra = Math.max(0f, SoundEq.peakDb(all) - SoundEq.peakDb(eq));
        float pre = (s.enabled ? s.preamp : 0f) - extra;
        int n = all.size();
        int[] t = new int[n];
        float[] fr = new float[n], g = new float[n], q = new float[n];
        for (int i = 0; i < n; i++) {
            SoundBand b = all.get(i);
            t[i] = b.type; fr[i] = b.freq; g[i] = b.gain; q[i] = b.q;
        }
        return new SoundEq.Spec(true, pre, t, fr, g, q);
    }

    /** Everything back to neutral (user presets are kept). Main thread. */
    static void resetAll(Context c) {
        SharedPreferences p = Prefs.get(c);
        SharedPreferences.Editor e = p.edit();
        for (String k : p.getAll().keySet()) {
            if (k.startsWith("sound.") && !k.equals(SoundEq.KEY_USER)) e.remove(k);
        }
        e.apply();
        LIVE.clear();
        SoundEq.reset();
        pushEq(c, SoundEq.get(c));
        for (int s = CROSSFEED_S; s <= REPLAYGAIN; s++) push(c, s);
    }
}
