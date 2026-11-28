package org.bidhata.player;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.media.audiofx.AudioEffect;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Bidhata EQ for every app. On a Bidhata-Q5 system the launcher holds a system-wide equalizer
 * on the output mix; the player hands it the curve (EQ + bass shelf) and switches its own engine
 * EQ off, so music is equalised once and every other app hears the same curve.
 *
 * The launcher answers each curve with a result code. If it didn't take it (an older system
 * without the effect, no launcher, the effect lost), the engine EQ does the work as before.
 * There is no direct USB path that would bypass Android's mixer: the engine only plays through
 * AudioTrack/OpenSL here (Flick's USB-direct output needs a registration this app never makes).
 */
final class SoundSystemEq {
    private SoundSystemEq() { }

    static final String ACTION = "org.bidhata.player.action.EQ_CHANGED";
    static final String LAUNCHER = "org.bidhata.launcher";
    private static final UUID IMPL = UUID.fromString("28656730-723c-4ac6-b76d-d320de93718c");
    private static final int RESULT_ON = 1;
    private static final int MAX_BANDS = 33;

    /** null until known: the first guess is whether the system has the effect at all */
    private static volatile Boolean on;
    private static final AtomicReference<SoundEq.Spec> PENDING = new AtomicReference<>();
    private static final AtomicBoolean IN_FLIGHT = new AtomicBoolean();
    private static final AtomicBoolean SENT_SAVED = new AtomicBoolean();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    /** Does the system EQ do the equalising (engine EQ off)? Any thread. */
    static boolean active(Context c) {
        Boolean v = on;
        if (v == null) {
            v = installed(c);
            if (on == null) on = v;
        }
        return v;
    }

    /** Once per process (the engine starting): the launcher gets the saved curve again. */
    static void sendSavedOnce(Context c, SoundEq.Spec saved) {
        if (SENT_SAVED.compareAndSet(false, true)) send(c, saved);
    }

    /** The newest curve goes out; while one is on its way, later ones collapse into one. */
    static void send(Context c, SoundEq.Spec s) {
        if (s == null) return;
        SENT_SAVED.set(true);
        final Context app = c.getApplicationContext();
        PENDING.set(s);
        if (IN_FLIGHT.compareAndSet(false, true)) MAIN.post(() -> next(app));
    }

    /** Main thread. */
    private static void next(final Context app) {
        final SoundEq.Spec s = PENDING.getAndSet(null);
        if (s == null) {
            IN_FLIGHT.set(false);
            // a curve may have arrived between the two lines above
            if (PENDING.get() != null && IN_FLIGHT.compareAndSet(false, true)) next(app);
            return;
        }
        int n = Math.min(MAX_BANDS, s.types.length);
        Intent i = new Intent(ACTION).setPackage(LAUNCHER)
                .addFlags(Intent.FLAG_RECEIVER_FOREGROUND) // a slider drag must not wait in line
                .putExtra("enabled", s.enabled)
                .putExtra("preamp", s.preamp)
                .putExtra("types", java.util.Arrays.copyOf(s.types, n))
                .putExtra("freqs", java.util.Arrays.copyOf(s.freqs, n))
                .putExtra("gains", java.util.Arrays.copyOf(s.gains, n))
                .putExtra("qs", java.util.Arrays.copyOf(s.qs, n));
        try {
            app.sendOrderedBroadcast(i, null, new BroadcastReceiver() {
                @Override public void onReceive(Context c, Intent r) {
                    answered(app, s, getResultCode() == RESULT_ON);
                    next(app);
                }
            }, MAIN, 0, null, null);
        } catch (RuntimeException e) {
            Log.w(PlaybackService.TAG, "system eq: " + e);
            answered(app, s, false);
            next(app);
        }
    }

    /** The launcher took the curve (or not): switch the engine EQ to match if that changed. */
    private static void answered(Context app, SoundEq.Spec s, boolean took) {
        Boolean was = on;
        on = took;
        if (was == null || was != took) {
            Log.i(PlaybackService.TAG, took ? "EQ: system-wide (every app)" : "EQ: in the player's engine");
            SoundSettings.reapplyEngineEq(app, s);
        }
    }

    private static boolean installed(Context c) {
        try {
            for (AudioEffect.Descriptor d : AudioEffect.queryEffects()) {
                if (IMPL.equals(d.uuid)) {
                    Intent i = new Intent(ACTION).setPackage(LAUNCHER);
                    return !c.getPackageManager().queryBroadcastReceivers(i, 0).isEmpty();
                }
            }
        } catch (Throwable e) {
            Log.w(PlaybackService.TAG, "system eq query: " + e);
        }
        return false;
    }
}
