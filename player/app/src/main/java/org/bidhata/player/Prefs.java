package org.bidhata.player;

import android.content.Context;
import android.content.SharedPreferences;

/** The player's settings in one file. Keys are prefixed by feature: "sound.", "library.", "queue.", "np.", "tools.". */
final class Prefs {
    private Prefs() { }
    static SharedPreferences get(Context c) {
        return c.getApplicationContext().getSharedPreferences("player", Context.MODE_PRIVATE);
    }
}
