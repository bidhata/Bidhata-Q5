package org.bidhata.launcher;

import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.provider.Settings;
import android.util.Log;

import java.io.File;

/**
 * First-boot setup state, kept in the launcher's own "setup" prefs (key setup_done).
 *
 * When to show the wizard is decided once, at the very first start of the launcher process
 * after the key appears missing, and the answer is stored:
 *  - fresh install (after a wipe): no other launcher prefs exist yet, and the package's first
 *    install time equals its last update time -> setup_done = false, the wizard shows;
 *  - unit upgraded from a build without the wizard: it already has launcher prefs (battery
 *    estimate, modules, boot name...) or the package manager saw the launcher change since it
 *    was first installed (system apps get a new update time when the image changes) ->
 *    setup_done = true, no wizard.
 * This has to run before anything else in the process writes prefs, so LockWatcher calls it
 * first thing. CM's cm_setup_wizard_completed is not used for this: q5_preinstall.sh sets it
 * at every boot so the Home key works on units that never finish the wizard.
 */
final class Setup {

    private static final String TAG = "BidhataSetup";
    private static final String PREFS = "setup";
    private static final String KEY_DONE = "setup_done";

    /** Wizard page to come back to after the Home key restarted it. */
    static int page;

    private Setup() {}

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static void decide(Context c) {
        SharedPreferences p = prefs(c);
        if (p.contains(KEY_DONE)) return;
        boolean fresh = !hasOtherPrefs(c) && !upgraded(c);
        Log.i(TAG, fresh ? "fresh install: setup wizard pending" : "existing unit: no setup wizard");
        // commit, not apply: a crash right after must not make us decide again with new prefs around
        p.edit().putBoolean(KEY_DONE, !fresh).commit();
    }

    static boolean needed(Context c) {
        return !prefs(c).getBoolean(KEY_DONE, true);
    }

    private static boolean hasOtherPrefs(Context c) {
        File dir = new File(c.getApplicationInfo().dataDir, "shared_prefs");
        String[] names = dir.list();
        if (names == null) return false;
        for (String n : names) if (!n.startsWith(PREFS + ".xml")) return true;
        return false;
    }

    private static boolean upgraded(Context c) {
        try {
            PackageInfo pi = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
            return pi.lastUpdateTime != pi.firstInstallTime;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Setup finished or skipped: remember it, and tell Android and LineageOS the device is set
     * up (Provision normally does the Android half; LineageOS ignores the Home key until its own
     * flag is set). Each write may fail on its own without stopping the others.
     */
    static void done(Context c) {
        prefs(c).edit().putBoolean(KEY_DONE, true).apply();
        page = 0;
        try {
            Settings.Global.putInt(c.getContentResolver(), Settings.Global.DEVICE_PROVISIONED, 1);
        } catch (RuntimeException e) {
            Log.w(TAG, "device_provisioned", e);
        }
        try {
            // Settings.Secure.USER_SETUP_COMPLETE is hidden API; this is its value
            Settings.Secure.putInt(c.getContentResolver(), "user_setup_complete", 1);
        } catch (RuntimeException e) {
            Log.w(TAG, "user_setup_complete", e);
        }
        try {
            // same as CMSettings.Secure.putInt without linking the CM SDK; the provider replaces
            // an existing row with the same name
            ContentValues v = new ContentValues();
            v.put("name", "cm_setup_wizard_completed");
            v.put("value", "1");
            c.getContentResolver().insert(Uri.parse("content://cmsettings/secure"), v);
        } catch (RuntimeException e) {
            Log.w(TAG, "cm_setup_wizard_completed", e);
        }
    }
}
