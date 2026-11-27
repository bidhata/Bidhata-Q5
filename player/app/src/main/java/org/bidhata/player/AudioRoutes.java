package org.bidhata.player;

import android.bluetooth.BluetoothA2dp;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothProfile;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

/**
 * What happens when the output changes: Bluetooth headphones disconnect or come back, wired
 * headphones are pulled or plugged back in, a USB DAC goes away. Event driven only (system
 * broadcasts); nothing runs in between. Main thread.
 *
 * Android usually sends "becoming noisy" first, which already paused us; the more specific
 * broadcast that follows tells us why, so we can resume later for the same reason.
 */
final class AudioRoutes {

    static final String K_BT_PAUSE = "queue.bt_pause", K_BT_RESUME = "queue.bt_resume",
            K_BT_RESUME_MIN = "queue.bt_resume_min", K_WIRED_RESUME = "queue.wired_resume",
            K_USB_PAUSE = "queue.usb_pause";
    /** hidden in the SDK, sent by Android 6 for USB headsets and DACs */
    private static final String USB_AUDIO_PLUG = "android.media.action.USB_AUDIO_DEVICE_PLUG";
    private static final long CAUSE_WINDOW_MS = 4000;

    private final PlaybackService svc;
    private final Handler main = new Handler(Looper.getMainLooper());
    private boolean registered;

    private long noisyPauseAt = -CAUSE_WINDOW_MS;
    private String btPausedDevice;
    private long btPausedAt;
    private boolean wiredPaused;

    AudioRoutes(PlaybackService svc) { this.svc = svc; }

    void register() {
        if (registered) return;
        IntentFilter f = new IntentFilter();
        f.addAction(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED);
        f.addAction(AudioManager.ACTION_HEADSET_PLUG);
        f.addAction(UsbManager.ACTION_USB_DEVICE_DETACHED);
        f.addAction(USB_AUDIO_PLUG);
        svc.registerReceiver(receiver, f);
        registered = true;
    }

    void unregister() {
        if (!registered) return;
        svc.unregisterReceiver(receiver);
        main.removeCallbacks(resume);
        registered = false;
    }

    /** The noisy broadcast just paused playback; the cause arrives next. */
    void pausedByNoisy() { noisyPauseAt = SystemClock.elapsedRealtime(); }

    /** The listener played or paused by hand: earlier reasons to resume no longer apply. */
    void forget() {
        btPausedDevice = null;
        wiredPaused = false;
        main.removeCallbacks(resume);
    }

    private SharedPreferences prefs() { return Prefs.get(svc); }

    private boolean justPaused() { return SystemClock.elapsedRealtime() - noisyPauseAt < CAUSE_WINDOW_MS; }

    /** Pause for an output change; true if music was playing (or had just been paused for it). */
    private boolean pauseForRoute() {
        boolean was = svc.isPlaying() || justPaused();
        if (svc.isPlaying()) svc.pause();
        forget();
        return was;
    }

    private final Runnable resume = new Runnable() {
        @Override public void run() { if (!svc.isPlaying()) svc.resume(); }
    };

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            String a = i.getAction();
            if (BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED.equals(a)) bluetooth(i);
            else if (AudioManager.ACTION_HEADSET_PLUG.equals(a)) wired(i);
            else if (UsbManager.ACTION_USB_DEVICE_DETACHED.equals(a)) usb(i);
            else if (USB_AUDIO_PLUG.equals(a) && i.getIntExtra("state", 1) == 0) usbAudioGone();
        }
    };

    private void bluetooth(Intent i) {
        int state = i.getIntExtra(BluetoothProfile.EXTRA_STATE, -1);
        BluetoothDevice d = i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
        String addr = d != null ? d.getAddress() : "";
        if (state == BluetoothProfile.STATE_DISCONNECTED) {
            if (!prefs().getBoolean(K_BT_PAUSE, true)) {
                // the listener wants music to carry on: undo the noisy pause
                if (justPaused() && !svc.isPlaying()) svc.resume();
                return;
            }
            if (pauseForRoute()) {
                btPausedDevice = addr;
                btPausedAt = SystemClock.elapsedRealtime();
            }
        } else if (state == BluetoothProfile.STATE_CONNECTED) {
            String was = btPausedDevice;
            btPausedDevice = null;
            if (was == null || !was.equals(addr) || !prefs().getBoolean(K_BT_RESUME, false)) return;
            long window = prefs().getInt(K_BT_RESUME_MIN, 5) * 60000L;
            if (SystemClock.elapsedRealtime() - btPausedAt > window) return;
            // give Android a moment to route audio to the headphones first
            main.removeCallbacks(resume);
            main.postDelayed(resume, 1500);
        }
    }

    private void wired(Intent i) {
        if (isInitialStickyBroadcast()) return;
        int state = i.getIntExtra("state", -1);
        if (state == 0) {
            if (pauseForRoute()) wiredPaused = true;
        } else if (state == 1) {
            boolean was = wiredPaused;
            wiredPaused = false;
            if (was && prefs().getBoolean(K_WIRED_RESUME, false)) {
                main.removeCallbacks(resume);
                main.postDelayed(resume, 1000);
            }
        }
    }

    private boolean isInitialStickyBroadcast() { return receiver.isInitialStickyBroadcast(); }

    private void usb(Intent i) {
        UsbDevice d = i.getParcelableExtra(UsbManager.EXTRA_DEVICE);
        if (d == null || !isAudio(d)) return;
        usbAudioGone();
    }

    private void usbAudioGone() {
        if (prefs().getBoolean(K_USB_PAUSE, true)) pauseForRoute();
    }

    private static boolean isAudio(UsbDevice d) {
        if (d.getDeviceClass() == UsbConstants.USB_CLASS_AUDIO) return true;
        for (int k = 0; k < d.getInterfaceCount(); k++) {
            if (d.getInterface(k).getInterfaceClass() == UsbConstants.USB_CLASS_AUDIO) return true;
        }
        return false;
    }
}
