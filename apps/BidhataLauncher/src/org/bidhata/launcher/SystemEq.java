package org.bidhata.launcher;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.media.audiofx.AudioEffect;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.RemoteException;
import android.util.Base64;
import android.util.Log;

import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.UUID;

/**
 * Bidhata EQ for every app: holds the system equalizer (libbidhataeq, on the output mix) for as
 * long as the phone is on, with the curve Bidhata Player last sent. The launcher process is
 * persistent, so the effect stays attached when the player is closed; the curve is saved here
 * and restored at boot. Main thread only.
 *
 * The player sends EQ_CHANGED (ordered, explicit, signature permission) with the whole curve;
 * the result code tells it whether the system EQ took it, otherwise it keeps its own EQ.
 */
final class SystemEq {

    private static final String TAG = "BidhataEq";
    static final UUID TYPE = UUID.fromString("59c87e39-04f4-4e26-9a84-9f6f2ff5f378");
    static final UUID IMPL = UUID.fromString("28656730-723c-4ac6-b76d-d320de93718c");
    static final String ACTION = "org.bidhata.player.action.EQ_CHANGED";
    /** result codes for the player */
    static final int RESULT_OFF = 0, RESULT_ON = 1;

    private static final int PARAM_CURVE = 1;
    private static final int MAX_BANDS = 33;
    private static final String PREFS = "system_eq", KEY_CURVE = "curve";

    private static final Handler main = new Handler(Looper.getMainLooper());
    private static Context app;
    private static AudioEffect fx;
    /** the blob the effect should hold: flat until the saved curve is read */
    private static byte[] curve = blob(false, 0f, new int[0], new float[0], new float[0], new float[0]);
    private static int retries;
    private static boolean fromPlayer; // a curve came in: the saved one is older
    private static IBinder flinger;

    private SystemEq() { }

    /** At launcher start: read the saved curve off the main thread, then attach. */
    static void start(Context c) {
        app = c.getApplicationContext();
        new Thread("bidhata-eq") {
            @Override public void run() {
                String saved = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_CURVE, null);
                final byte[] b = saved != null ? decode(saved) : null;
                main.post(new Runnable() {
                    @Override public void run() {
                        if (b != null && !fromPlayer) curve = b;
                        if (fx == null) attach();
                    }
                });
            }
        }.start();
    }

    /** True when the system EQ holds this curve now. */
    static boolean apply(Context c, byte[] b) {
        if (app == null) app = c.getApplicationContext();
        curve = b;
        fromPlayer = true;
        retries = 0;
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY_CURVE, Base64.encodeToString(b, Base64.NO_WRAP)).apply();
        return fx == null ? attach() : send();
    }

    /** New effect with the current curve; true when it took the curve. */
    private static boolean attach() {
        main.removeCallbacks(retry);
        release();
        try {
            fx = create();
        } catch (Throwable e) {
            fx = null;
            // mediaserver still starting, or restarting: try again a little later
            Log.w(TAG, "attach failed: " + e + (installed() ? "" : " (effect library not loaded)"));
            later();
            return false;
        }
        fx.setControlStatusListener(new AudioEffect.OnControlStatusChangeListener() {
            @Override public void onControlStatusChange(AudioEffect e, boolean granted) {
                // someone else took our effect: ask for it back
                if (!granted) later();
            }
        });
        watchMediaServer();
        if (!send()) return false;
        retries = 0;
        Log.i(TAG, "attached to the output mix");
        return true;
    }

    /** Attach again after 1, 2, 4 ... 30 s; after 10 tries wait for the next curve instead. */
    private static void later() {
        main.removeCallbacks(retry);
        if (retries >= 10) {
            Log.w(TAG, "giving up until the next curve");
            return;
        }
        main.postDelayed(retry, Math.min(30000, 1000L << Math.min(retries++, 5)));
    }

    /** Hand the curve to the effect; on any failure start over with a new one. */
    private static boolean send() {
        try {
            if (!fx.hasControl()) {
                later();
                return false;
            }
            int r = setParameter(fx, intBytes(PARAM_CURVE), curve);
            if (r != AudioEffect.SUCCESS) {
                Log.w(TAG, "curve refused: " + r);
                if (r == AudioEffect.ERROR_DEAD_OBJECT) later();
                return false;
            }
            // off: AudioFlinger stops calling the effect at all
            fx.setEnabled(ByteBuffer.wrap(curve).order(ByteOrder.nativeOrder()).getInt(0) != 0);
            return true;
        } catch (Throwable e) {
            Log.w(TAG, "curve not sent: " + e);
            later();
            return false;
        }
    }

    private static final Runnable retry = new Runnable() {
        @Override public void run() { attach(); }
    };

    private static void release() {
        if (fx == null) return;
        try { fx.release(); } catch (Throwable ignored) { }
        fx = null;
    }

    /** The effect dies with mediaserver, and Java isn't told: watch its binder ourselves. */
    private static void watchMediaServer() {
        IBinder b;
        try {
            b = (IBinder) Class.forName("android.os.ServiceManager")
                    .getMethod("getService", String.class).invoke(null, "media.audio_flinger");
        } catch (Throwable e) {
            Log.w(TAG, "can't watch mediaserver: " + e);
            return;
        }
        if (b == null || b == flinger) return;
        try {
            b.linkToDeath(new IBinder.DeathRecipient() {
                @Override public void binderDied() {
                    main.post(new Runnable() {
                        @Override public void run() {
                            Log.w(TAG, "mediaserver restarted, attaching again");
                            flinger = null;
                            release(); // its native side is gone; this frees ours
                            retries = 0;
                            later();
                        }
                    });
                }
            }, 0);
            flinger = b;
        } catch (RemoteException e) {
            later(); // died while we looked
        }
    }

    // The calls below are hidden in the SDK (public in the platform): reached by reflection so the
    // launcher also compiles against the plain SDK (CI).

    /** new AudioEffect(type, uuid, priority, session 0 = the output mix) */
    private static AudioEffect create() throws Throwable {
        Constructor<AudioEffect> k = AudioEffect.class.getConstructor(UUID.class, UUID.class, int.class, int.class);
        try {
            return k.newInstance(TYPE, IMPL, Integer.MAX_VALUE, 0);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }

    private static Method setParam;

    private static int setParameter(AudioEffect e, byte[] param, byte[] value) throws Throwable {
        if (setParam == null) setParam = AudioEffect.class.getMethod("setParameter", byte[].class, byte[].class);
        try {
            return (Integer) setParam.invoke(e, param, value);
        } catch (InvocationTargetException x) {
            throw x.getCause();
        }
    }

    private static boolean installed() {
        try {
            for (AudioEffect.Descriptor d : AudioEffect.queryEffects()) {
                if (IMPL.equals(d.uuid)) return true;
            }
        } catch (Throwable ignored) { }
        return false;
    }

    // ---- the curve: int enabled, float preamp dB, int n, n x {int type, float Hz, float dB, float Q} ----

    static byte[] blob(boolean enabled, float preamp, int[] t, float[] f, float[] g, float[] q) {
        int n = t.length;
        ByteBuffer b = ByteBuffer.allocate(12 + 16 * n).order(ByteOrder.nativeOrder());
        b.putInt(enabled ? 1 : 0).putFloat(preamp).putInt(n);
        for (int i = 0; i < n; i++) b.putInt(t[i]).putFloat(f[i]).putFloat(g[i]).putFloat(q[i]);
        return b.array();
    }

    /** null if the intent's arrays don't make a curve */
    static byte[] fromIntent(Intent i) {
        int[] t = i.getIntArrayExtra("types");
        float[] f = i.getFloatArrayExtra("freqs"), g = i.getFloatArrayExtra("gains"), q = i.getFloatArrayExtra("qs");
        if (t == null || f == null || g == null || q == null) return null;
        int n = t.length;
        if (n > MAX_BANDS || f.length != n || g.length != n || q.length != n) return null;
        return blob(i.getBooleanExtra("enabled", false), i.getFloatExtra("preamp", 0f), t, f, g, q);
    }

    private static byte[] decode(String s) {
        try {
            byte[] b = Base64.decode(s, Base64.NO_WRAP);
            return b.length >= 12 && b.length == 12 + 16 * ByteBuffer.wrap(b, 8, 4).order(ByteOrder.nativeOrder()).getInt() ? b : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static byte[] intBytes(int v) {
        return ByteBuffer.allocate(4).order(ByteOrder.nativeOrder()).putInt(v).array();
    }

    /** EQ_CHANGED from the player (it holds our signature permission). */
    public static final class Receiver extends BroadcastReceiver {
        @Override public void onReceive(Context c, Intent i) {
            if (!ACTION.equals(i.getAction())) return;
            byte[] b = fromIntent(i);
            boolean on = false;
            if (b != null) {
                on = apply(c, b);
            } else {
                Log.w(TAG, "malformed curve from " + i.getPackage());
            }
            if (isOrderedBroadcast()) setResultCode(on ? RESULT_ON : RESULT_OFF);
        }
    }
}
