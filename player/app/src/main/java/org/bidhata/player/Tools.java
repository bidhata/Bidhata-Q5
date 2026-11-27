package org.bidhata.player;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Entry points of the Tools feature for other screens, plus small helpers the tools share.
 * Everything here is safe to call on the main thread.
 */
final class Tools {
    private Tools() { }

    // ---- entry points (other areas wire these, e.g. a song's long-press menu) ----

    /** Opens the tag editor for one song. */
    static void editTags(Activity a, Track t) {
        List<Track> one = new ArrayList<>();
        one.add(t);
        editTags(a, one);
    }

    /** Opens the tag editor for several songs (an album or folder): common fields apply to all. */
    static void editTags(Activity a, List<Track> tracks) {
        if (tracks == null || tracks.isEmpty()) return;
        String[] paths = new String[tracks.size()];
        for (int i = 0; i < paths.length; i++) paths[i] = tracks.get(i).path;
        Intent i = new Intent(a, TagEditorActivity.class);
        if (paths.length <= 300) {
            i.putExtra(TagEditorActivity.EXTRA_PATHS, paths);
        } else {
            // a big folder would overflow the intent: hand the list over in a file
            java.io.File f = new java.io.File(a.getCacheDir(), "tag_paths.txt");
            try {
                java.io.Writer w = new java.io.OutputStreamWriter(new java.io.FileOutputStream(f), "UTF-8");
                try { w.write(android.text.TextUtils.join("\n", paths)); } finally { w.close(); }
            } catch (java.io.IOException e) {
                return;
            }
            i.putExtra(TagEditorActivity.EXTRA_PATHS_FILE, f.getPath());
        }
        a.startActivity(i);
    }

    /** Opens the cover screen for the song's album (pick an image file or search online). */
    static void coverArt(Activity a, Track t) {
        a.startActivity(new Intent(a, CoverSearchActivity.class).putExtra(CoverSearchActivity.EXTRA_PATH, t.path)
                .putExtra(CoverSearchActivity.EXTRA_TRACK, new String[] { t.title, t.artist, t.album })
                .putExtra(CoverSearchActivity.EXTRA_ALBUM_ID, t.albumId));
    }

    /** Opens the ReplayGain scanner screen. */
    static void replayGain(Activity a) {
        a.startActivity(new Intent(a, ReplayGainScanActivity.class));
    }

    // ---- shared helpers ----

    /** Wires the on-screen back arrow of tools_header (the Q5 may have no Back key). */
    static void back(final Activity a, android.view.View root) {
        android.view.View b = root.findViewById(R.id.tools_back);
        if (b != null) b.setOnClickListener(new android.view.View.OnClickListener() {
            @Override public void onClick(android.view.View v) { a.finish(); }
        });
    }

    static void back(Activity a) { back(a, a.getWindow().getDecorView()); }

    /** Shows a dialog that a tap outside always closes (every dialog here also has a Cancel/OK button). */
    static android.app.AlertDialog show(android.app.AlertDialog.Builder b) {
        android.app.AlertDialog d = b.create();
        d.setCanceledOnTouchOutside(true);
        d.show();
        return d;
    }

    /** Finds a song of the library by path (null when the library has not been read or lacks it). */
    static Track track(String path) {
        for (Track t : Library.songs()) if (t.path.equals(path)) return t;
        return null;
    }

    /** True when a network is up, and (if asked) it is Wi-Fi or Ethernet rather than mobile data. */
    static boolean online(Context c, boolean wifiOnly) {
        ConnectivityManager cm = (ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE);
        NetworkInfo n = cm == null ? null : cm.getActiveNetworkInfo();
        if (n == null || !n.isConnected()) return false;
        return !wifiOnly || n.getType() == ConnectivityManager.TYPE_WIFI || n.getType() == ConnectivityManager.TYPE_ETHERNET;
    }

    /** A string from engine JSON; JSON null and missing keys give "" (optString would say "null"). */
    static String str(JSONObject o, String key) {
        if (o == null || !o.has(key) || o.isNull(key)) return "";
        return o.optString(key, "").trim();
    }

    /** The song the player is on right now, or null. Main thread. */
    static String playingPath() {
        PlaybackService s = PlaybackService.get();
        Track t = s == null ? null : s.current();
        return t == null ? null : t.path;
    }

    /** The file playing now and the one queued after it (already being decoded for gapless). */
    static java.util.Set<String> busyPaths() {
        java.util.Set<String> out = new java.util.HashSet<>();
        PlaybackService s = PlaybackService.get();
        if (s == null || s.current() == null) return out;
        out.add(s.current().path);
        java.util.List<Track> q = s.queue();
        int i = s.index();
        if (i + 1 < q.size()) out.add(q.get(i + 1).path);
        return out;
    }
}
