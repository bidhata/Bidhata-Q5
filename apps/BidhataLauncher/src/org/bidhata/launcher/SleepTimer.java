package org.bidhata.launcher;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.KeyEvent;

/**
 * Sleep timer: when it fires, the music fades out over ten seconds, the player is paused and the
 * volume is put back where it was. An exact alarm, so it also fires while the player dozes.
 */
public final class SleepTimer extends BroadcastReceiver {

    private static final String TAG = "BidhataSleep";
    private static final String PREFS = "sleep_timer";
    private static final long FADE_MS = 10000;
    private static final int FADE_STEPS = 20;

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static PendingIntent intent(Context c) {
        return PendingIntent.getBroadcast(c, 0, new Intent(c, SleepTimer.class),
                PendingIntent.FLAG_UPDATE_CURRENT);
    }

    /** 0 minutes = off. */
    static void set(Context c, int minutes) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        am.cancel(intent(c));
        if (minutes <= 0) {
            prefs(c).edit().remove("ends").apply();
            return;
        }
        long ends = System.currentTimeMillis() + minutes * 60000L;
        am.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP,
                SystemClock.elapsedRealtime() + minutes * 60000L, intent(c));
        prefs(c).edit().putLong("ends", ends).apply();
        Log.i(TAG, "music stops in " + minutes + " min");
    }

    /** Wall-clock end time, or 0 when no timer is set (or it already ran). */
    static long ends(Context c) {
        long e = prefs(c).getLong("ends", 0);
        return e > System.currentTimeMillis() ? e : 0;
    }

    /** At boot: a timer can't outlive a restart, but a fade it interrupted must not leave the volume low. */
    static void recover(Context c) {
        SharedPreferences p = prefs(c);
        int vol = p.getInt("restore", -1);
        if (vol >= 0) {
            ((AudioManager) c.getSystemService(Context.AUDIO_SERVICE))
                    .setStreamVolume(AudioManager.STREAM_MUSIC, vol, 0);
            p.edit().remove("restore").apply();
        }
        p.edit().remove("ends").apply();
    }

    @Override
    public void onReceive(Context ctx, Intent i) {
        final Context c = ctx.getApplicationContext();
        final AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        final int start = am.getStreamVolume(AudioManager.STREAM_MUSIC);
        prefs(c).edit().remove("ends").putInt("restore", start).apply();
        final PendingResult done = goAsync();
        final Handler h = new Handler(Looper.getMainLooper());
        Log.i(TAG, "sleep timer: fading out");
        for (int s = 1; s <= FADE_STEPS; s++) {
            final int step = s;
            h.postDelayed(new Runnable() {
                @Override public void run() {
                    if (step < FADE_STEPS) {
                        am.setStreamVolume(AudioManager.STREAM_MUSIC,
                                start * (FADE_STEPS - step) / FADE_STEPS, 0);
                        return;
                    }
                    long t = SystemClock.uptimeMillis();
                    am.dispatchMediaKeyEvent(new KeyEvent(t, t, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PAUSE, 0));
                    am.dispatchMediaKeyEvent(new KeyEvent(t, t, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PAUSE, 0));
                    // give the player a moment to stop before the volume comes back
                    h.postDelayed(new Runnable() {
                        @Override public void run() {
                            am.setStreamVolume(AudioManager.STREAM_MUSIC, start, 0);
                            prefs(c).edit().remove("restore").apply();
                            Log.i(TAG, "sleep timer: paused, volume restored");
                            done.finish();
                        }
                    }, 800);
                }
            }, FADE_MS * step / FADE_STEPS);
        }
    }
}
