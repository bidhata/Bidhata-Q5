package org.bidhata.player;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Network came back: send the listens that waited. Scrobbler enables this receiver only while
 * something waits, so on a normal day it never wakes the app.
 */
public class ScrobbleNetReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        if (!Tools.online(c, Scrobbler.wifiOnly(c))) return;
        final PendingResult r = goAsync();
        Scrobbler.sendNow(c, new Runnable() {
            @Override public void run() { r.finish(); }
        });
    }
}
