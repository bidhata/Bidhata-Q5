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
        if (!AudiobookService.hasJob(c)) return;
        c.startService(new Intent(c, AudiobookService.class).setAction(AudiobookService.ACTION_RESUME));
    }
}
