package org.bidhata.voice;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Picks an unfinished audiobook up again when the charger is connected or the player restarts.
 * Enabled only while there is such a job (AudiobookService.setReceiver).
 */
public class AudiobookPowerReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        String a = i.getAction();
        if (!Intent.ACTION_POWER_CONNECTED.equals(a) && !Intent.ACTION_BOOT_COMPLETED.equals(a)) return;
        if (!AudiobookService.hasJob(c)) return;
        // keep the CPU up until the service has taken its own wake lock
        android.os.PowerManager pm = (android.os.PowerManager) c.getSystemService(Context.POWER_SERVICE);
        pm.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "BidhataVoice:resume").acquire(10000);
        c.startService(new Intent(c, AudiobookService.class).setAction(AudiobookService.ACTION_RESUME));
    }
}
