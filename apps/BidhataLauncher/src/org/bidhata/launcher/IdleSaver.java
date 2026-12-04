package org.bidhata.launcher;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothProfile;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.media.AudioManager;
import android.net.wifi.WifiManager;
import android.os.BatteryManager;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;

/**
 * Two switches that cut the idle drain of a player that is not being used.
 *
 * The Q5 draws about 60 mA while suspended (a few mA is normal) and the cause is not known, so
 * these do not wait for it: after the screen has been off for a while with nothing playing and
 * no charger, either
 *  - Bluetooth and Wi-Fi are switched off (they come back when the screen comes on), or
 *  - the player is turned off completely (the power button starts it again).
 *
 * One timer per switch: an exact alarm set when the screen turns off and cancelled when it
 * turns on, so nothing runs in between. The delays are minutes, read at every screen-off from
 * persist.bidhata.idle.radios_min (default 10) and persist.bidhata.idle.off_min (default 30);
 * 0 disables that step. A busy player postpones both by five minutes: any recording (Recorder,
 * FM, which records the tuner in indirect mode), FM linked straight to the earphones (an audio
 * patch from the tuner), or sound on the media or alarm stream in the
 * last 60 s (music, video, read-aloud with its pauses between sentences).
 *
 * Test hooks (not persistent): debug.bidhata.idle.dry=1 logs "would turn off" instead of shutting
 * down; debug.bidhata.idle.nocharger=1 treats a plugged-in cable as no charger.
 */
final class IdleSaver extends BroadcastReceiver {

    private static final String TAG = "BidhataIdle";
    static final String ID_RADIOS = "idle_radios";
    static final String ID_OFF = "idle_off";
    private static final String PREFS = "idle_saver";
    private static final String KEY_BT = "we_turned_bt_off";
    private static final String KEY_WIFI = "we_turned_wifi_off";
    private static final String ACTION_PREFIX = "org.bidhata.launcher.IDLE_";
    private static final long BUSY_RETRY_MS = 5 * 60 * 1000;

    private final Context ctx;
    private final boolean radios;
    private final String action;
    private final PendingIntent alarm;

    private IdleSaver(Context ctx, boolean radios) {
        this.ctx = ctx;
        this.radios = radios;
        this.action = ACTION_PREFIX + (radios ? "RADIOS" : "OFF");
        this.alarm = PendingIntent.getBroadcast(ctx, 0, new Intent(action).setPackage(ctx.getPackageName()),
                PendingIntent.FLAG_UPDATE_CURRENT);
    }

    static final Module RADIOS = module(true);
    static final Module OFF = module(false);

    private static Module module(final boolean radios) {
        return new Module() {
            private IdleSaver s;
            @Override public String id() { return radios ? ID_RADIOS : ID_OFF; }
            @Override public int title() { return radios ? R.string.mod_idle_radios : R.string.mod_idle_off; }
            @Override public int summary() { return radios ? R.string.mod_idle_radios_hint : R.string.mod_idle_off_hint; }
            @Override public void start(Context app) {
                s = new IdleSaver(app, radios);
                IntentFilter f = new IntentFilter(Intent.ACTION_SCREEN_OFF);
                f.addAction(Intent.ACTION_SCREEN_ON);
                f.addAction(Intent.ACTION_POWER_DISCONNECTED);
                f.addAction(s.action);
                app.registerReceiver(s, f);
                // after a power-off or a launcher restart the radios may still be ours to give back
                if (radios) s.restore();
                if (!isInteractive(app)) s.arm(delayMs());
            }
            @Override public void stop(Context app) {
                if (s == null) return;
                app.unregisterReceiver(s);
                s.cancel();
                if (radios) s.restore();
                s = null;
            }
            private long delayMs() { return IdleSaver.delayMs(radios); }
        };
    }

    @Override
    public void onReceive(Context c, Intent i) {
        String a = i.getAction();
        if (Intent.ACTION_SCREEN_OFF.equals(a) || Intent.ACTION_POWER_DISCONNECTED.equals(a)) {
            if (!isInteractive(ctx)) arm(delayMs(radios));
        } else if (Intent.ACTION_SCREEN_ON.equals(a)) {
            cancel();
            if (radios) restore();
        } else if (action.equals(a)) {
            fire();
        }
    }

    /** Delay in ms for a step; 0 (or a bad value) = step disabled. */
    private static long delayMs(boolean radios) {
        String v = Root.sysprop(radios ? "persist.bidhata.idle.radios_min" : "persist.bidhata.idle.off_min");
        float min = radios ? 10f : 30f;
        try {
            if (!v.isEmpty()) min = Float.parseFloat(v.trim());
        } catch (NumberFormatException e) {
            // keep the default
        }
        return min > 0 ? (long) (min * 60000f) : 0;
    }

    private static boolean isInteractive(Context c) {
        return ((PowerManager) c.getSystemService(Context.POWER_SERVICE)).isInteractive();
    }

    private void arm(long delay) {
        cancel();
        if (delay <= 0 || isCharging()) return;
        ((AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE)).setExactAndAllowWhileIdle(
                AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + delay, alarm);
        Log.i(TAG, (radios ? "radios" : "off") + " step armed in " + delay / 1000 + " s");
    }

    private void cancel() {
        ((AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE)).cancel(alarm);
    }

    private boolean isCharging() {
        if ("1".equals(Root.sysprop("debug.bidhata.idle.nocharger"))) return false;
        Intent b = ctx.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        return b != null && b.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0;
    }

    private void fire() {
        if (isInteractive(ctx) || isCharging()) return;
        String busy = busyReason();
        if (busy != null) {
            Log.i(TAG, busy + ": postponed");
            arm(BUSY_RETRY_MS);
            return;
        }
        if (radios) radiosOff(); else powerOff();
    }

    /** Recording sources: DEFAULT..UNPROCESSED (0-9) and RADIO_TUNER (FM in indirect mode). */
    private static final int[] SOURCES = {0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 1998};
    /** Streams that mean someone is listening: MUSIC (players, video, TTS on Android 6) and ALARM. */
    private static final int[] STREAMS = {AudioManager.STREAM_MUSIC, AudioManager.STREAM_ALARM};
    /**
     * Sound that stopped this recently still counts. Offline read-aloud pauses about twice the
     * sentence length between sentences (synthesis runs 2-3x slower than real time), so 60 s.
     */
    private static final int RECENT_MS = 60000;

    /** AudioSystem.DEVICE_IN_FM_TUNER (hidden constant). */
    private static final int DEVICE_IN_FM_TUNER = 0x80000000 | 0x2000;

    /**
     * FM on earphones does not record or play a stream: FmService links the tuner straight to the
     * earphones with an audio patch. A patch whose source is the FM tuner = FM is playing.
     */
    private static boolean fmPatchActive() {
        try {
            return fmPatchActiveOrThrow();
        } catch (Exception e) {
            Log.w(TAG, "audio patch check failed", e);
            return false;
        }
    }

    private static boolean fmPatchActiveOrThrow() throws Exception {
        java.util.ArrayList<Object> patches = new java.util.ArrayList<>();
        AudioManager.class.getMethod("listAudioPatches", java.util.ArrayList.class).invoke(null, patches);
        for (Object p : patches) {
            Object[] srcs = (Object[]) p.getClass().getMethod("sources").invoke(p);
            if (srcs == null) continue;
            for (Object cfg : srcs) {
                Object port = cfg.getClass().getMethod("port").invoke(cfg);
                if (port == null || !"android.media.AudioDevicePort".equals(port.getClass().getName())) continue;
                if ((Integer) port.getClass().getMethod("type").invoke(port) == DEVICE_IN_FM_TUNER) return true;
            }
        }
        return false;
    }

    /** Why the player is in use, or null if it is idle. */
    private String busyReason() {
        try {
            Class<?> as = Class.forName("android.media.AudioSystem");
            java.lang.reflect.Method src = as.getMethod("isSourceActive", int.class);
            for (int s : SOURCES) {
                if ((Boolean) src.invoke(null, s)) return "recording (source " + s + ")";
            }
            java.lang.reflect.Method st = as.getMethod("isStreamActive", int.class, int.class);
            for (int s : STREAMS) {
                if ((Boolean) st.invoke(null, s, RECENT_MS)) return "audio (stream " + s + ")";
            }
            if (fmPatchActive()) return "FM (direct to earphones)";
            return null;
        } catch (Exception e) {
            // hidden API not reachable: fall back to the public check, never treat errors as idle
            Log.w(TAG, "AudioSystem check failed, using isMusicActive", e);
            AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            return am.isMusicActive() ? "audio" : null;
        }
    }

    private void radiosOff() {
        SharedPreferences p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        BluetoothAdapter bt = BluetoothAdapter.getDefaultAdapter();
        // a connected Bluetooth headphone is left alone: it may be what wakes the player
        if (bt != null && bt.isEnabled()
                && bt.getProfileConnectionState(BluetoothProfile.A2DP) != BluetoothProfile.STATE_CONNECTED) {
            Log.i(TAG, "idle: Bluetooth off");
            p.edit().putBoolean(KEY_BT, true).commit();
            bt.disable();
        }
        WifiManager wm = (WifiManager) ctx.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        if (wm != null && wm.isWifiEnabled()) {
            Log.i(TAG, "idle: Wi-Fi off");
            p.edit().putBoolean(KEY_WIFI, true).commit();
            wm.setWifiEnabled(false);
        }
    }

    /** Gives back what radiosOff() took, and nothing the user switched off themselves. */
    private void restore() {
        SharedPreferences p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        boolean bt = p.getBoolean(KEY_BT, false);
        boolean wifi = p.getBoolean(KEY_WIFI, false);
        if (!bt && !wifi) return;
        p.edit().putBoolean(KEY_BT, false).putBoolean(KEY_WIFI, false).commit();
        if (bt) {
            BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
            if (a != null && !a.isEnabled()) {
                Log.i(TAG, "screen on: Bluetooth back on");
                a.enable();
            }
        }
        if (wifi) {
            WifiManager wm = (WifiManager) ctx.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm != null && !wm.isWifiEnabled()) {
                Log.i(TAG, "screen on: Wi-Fi back on");
                wm.setWifiEnabled(true);
            }
        }
    }

    private void powerOff() {
        if ("1".equals(Root.sysprop("debug.bidhata.idle.dry"))) {
            Log.w(TAG, "dry run: would turn off now");
            return;
        }
        Log.w(TAG, "idle: turning off");
        Intent shut = new Intent("android.intent.action.ACTION_REQUEST_SHUTDOWN");
        shut.putExtra("android.intent.extra.KEY_CONFIRM", false);
        shut.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        ctx.startActivity(shut);
    }
}
