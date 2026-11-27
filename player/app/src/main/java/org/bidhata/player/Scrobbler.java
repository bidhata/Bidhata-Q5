package org.bidhata.player;

import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.Looper;

import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Scrobbling to Last.fm and ListenBrainz. The playback service calls onTrackStarted/Finished on
 * the main thread; everything here hands off to one worker thread and returns at once.
 *
 * A song counts when it is longer than 30 seconds and played for at least half its length or
 * 4 minutes, whichever is less (the Last.fm rule, which ListenBrainz follows too). Counted songs
 * go into a queue file first and are sent in batches when a network is there (Wi-Fi only unless
 * the user allows otherwise). While anything waits, a connectivity receiver is switched on to
 * send it when Wi-Fi comes back; with an empty queue it is switched off again. No timers.
 *
 * Nothing is sent anywhere unless the user turned that service on and signed in.
 */
final class Scrobbler {
    private Scrobbler() { }

    static final String P_LFM_ON = "tools.scrobble.lfm.on", P_LFM_USER = "tools.scrobble.lfm.user", P_LFM_KEY = "tools.scrobble.lfm.session";
    static final String P_LB_ON = "tools.scrobble.lb.on", P_LB_USER = "tools.scrobble.lb.user", P_LB_TOKEN = "tools.scrobble.lb.token";
    static final String P_WIFI = "tools.scrobble.wifi_only";

    private static final ExecutorService worker = Executors.newSingleThreadExecutor();
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static ScrobbleQueue queue;
    /** waiting listens, for the screens; -1 until the queue was read */
    private static volatile int pending = -1;

    // main thread: the song now playing and when it began
    private static String startedPath;
    private static long startedAt;

    // ---- called by PlayEvents (main thread) ----

    static void onTrackStarted(Context c, Track t) {
        if (t == null) return;
        startedPath = t.path;
        startedAt = System.currentTimeMillis();
        final Context app = c.getApplicationContext();
        if (!lastFm(app) && !listenBrainz(app)) return;
        final ScrobbleQueue.Listen l = listen(t, startedAt);
        if (l == null) return;
        worker.execute(new Runnable() {
            @Override public void run() {
                if (!Tools.online(app, wifiOnly(app))) return;
                SharedPreferences p = Prefs.get(app);
                if (lastFm(app) && !ScrobbleLastFm.nowPlaying(p.getString(P_LFM_KEY, ""), l)) signOut(app, ScrobbleQueue.LASTFM);
                if (listenBrainz(app) && !ScrobbleListenBrainz.nowPlaying(p.getString(P_LB_TOKEN, ""), l)) signOut(app, ScrobbleQueue.LISTENBRAINZ);
            }
        });
    }

    static void onTrackFinished(Context c, Track t, long playedMs) {
        if (t == null) return;
        final Context app = c.getApplicationContext();
        final boolean lfm = lastFm(app), lb = listenBrainz(app);
        if (!lfm && !lb) return;
        if (!counts(t.durationMs, playedMs)) return;
        long began = t.path.equals(startedPath) ? startedAt : System.currentTimeMillis() - playedMs;
        final ScrobbleQueue.Listen l = listen(t, began);
        if (l == null) return;
        l.lfm = lfm;
        l.lb = lb;
        worker.execute(new Runnable() {
            @Override public void run() {
                q(app).add(l);
                send(app);
            }
        });
    }

    /** The scrobble rule: longer than 30 s, and played for half of it or 4 minutes. */
    static boolean counts(long durationMs, long playedMs) {
        return durationMs > 30000 && playedMs >= Math.min(durationMs / 2, 240000);
    }

    /**
     * Artist and title as the services want them. Untagged downloads have no artist; the file
     * name usually says "Artist - Title". Without any artist the song can't be scrobbled.
     */
    private static ScrobbleQueue.Listen listen(Track t, long startedAtMs) {
        String artist = t.artist, title = t.title, album = t.album;
        boolean realAlbum = !album.isEmpty() && !album.equals(new java.io.File(t.folder()).getName());
        if (artist.isEmpty()) {
            ToolsNames.Guess g = ToolsNames.fromPath(t.path);
            if (g.artist.isEmpty()) return null;
            artist = g.artist;
            title = g.title;
        }
        ScrobbleQueue.Listen l = new ScrobbleQueue.Listen();
        l.artist = artist;
        l.title = title;
        l.album = realAlbum ? album : "";
        l.durationS = t.durationMs / 1000;
        l.startedAt = startedAtMs / 1000;
        return l;
    }

    // ---- state for the screens ----

    static boolean lastFm(Context c) {
        SharedPreferences p = Prefs.get(c);
        return ScrobbleKeys.haveLastFm() && p.getBoolean(P_LFM_ON, false) && !p.getString(P_LFM_KEY, "").isEmpty();
    }

    static boolean listenBrainz(Context c) {
        SharedPreferences p = Prefs.get(c);
        return p.getBoolean(P_LB_ON, false) && !p.getString(P_LB_TOKEN, "").isEmpty();
    }

    static boolean wifiOnly(Context c) { return Prefs.get(c).getBoolean(P_WIFI, true); }

    static int pending() { return pending; }

    /** One line for the Tools screen, or null when scrobbling is off. */
    static String summary(Context c) {
        boolean lfm = lastFm(c), lb = listenBrainz(c);
        if (!lfm && !lb) return null;
        String s = lfm && lb ? c.getString(R.string.tools_scrobble_both)
                : c.getString(lfm ? R.string.tools_lastfm : R.string.tools_listenbrainz);
        if (pending > 0) s += " · " + c.getResources().getQuantityString(R.plurals.tools_waiting, pending, pending);
        return s;
    }

    /** Reads the queue size (worker thread), then runs done on the main thread. */
    static void refresh(Context c, final Runnable done) {
        final Context app = c.getApplicationContext();
        worker.execute(new Runnable() {
            @Override public void run() {
                q(app);
                main.post(done);
            }
        });
    }

    /** Sends what waits, if allowed now. done (main thread, may be null) runs afterwards. */
    static void sendNow(Context c, final Runnable done) {
        final Context app = c.getApplicationContext();
        worker.execute(new Runnable() {
            @Override public void run() {
                send(app);
                if (done != null) main.post(done);
            }
        });
    }

    /** Signing out also forgets that service's unsent listens. Main or worker thread. */
    static void signOut(Context c, final String service) {
        final Context app = c.getApplicationContext();
        SharedPreferences.Editor e = Prefs.get(app).edit();
        if (ScrobbleQueue.LASTFM.equals(service)) e.remove(P_LFM_KEY).remove(P_LFM_USER).putBoolean(P_LFM_ON, false);
        else e.remove(P_LB_TOKEN).remove(P_LB_USER).putBoolean(P_LB_ON, false);
        e.apply();
        worker.execute(new Runnable() {
            @Override public void run() {
                q(app).drop(service);
                pending = queue.size();
                watchNetwork(app);
            }
        });
    }

    // ---- worker thread ----

    private static ScrobbleQueue q(Context app) {
        if (queue == null) queue = new ScrobbleQueue(app);
        pending = queue.size();
        return queue;
    }

    private static void send(Context app) {
        ScrobbleQueue q = q(app);
        if (q.size() > 0 && Tools.online(app, wifiOnly(app))) {
            SharedPreferences p = Prefs.get(app);
            if (lastFm(app)) sendAll(app, q, ScrobbleQueue.LASTFM, p.getString(P_LFM_KEY, ""));
            if (listenBrainz(app)) sendAll(app, q, ScrobbleQueue.LISTENBRAINZ, p.getString(P_LB_TOKEN, ""));
        }
        pending = q.size();
        watchNetwork(app);
    }

    private static void sendAll(Context app, ScrobbleQueue q, String service, String secret) {
        boolean lfm = ScrobbleQueue.LASTFM.equals(service);
        // bounded, so a service that keeps saying "fine" without progress can't spin forever
        for (int round = 0; round < 100; round++) {
            List<ScrobbleQueue.Listen> batch = q.pending(service, lfm ? ScrobbleLastFm.BATCH : ScrobbleListenBrainz.BATCH);
            if (batch.isEmpty()) return;
            ScrobbleLastFm.Result r = submit(lfm, secret, batch);
            if (r == ScrobbleLastFm.Result.DROP && batch.size() > 1) {
                // one bad entry shouldn't sink the rest: send them one by one
                for (ScrobbleQueue.Listen l : batch) {
                    List<ScrobbleQueue.Listen> one = Collections.singletonList(l);
                    r = submit(lfm, secret, one);
                    if (r == ScrobbleLastFm.Result.OK || r == ScrobbleLastFm.Result.DROP) q.sent(one, service);
                    else break;
                }
                if (r == ScrobbleLastFm.Result.OK || r == ScrobbleLastFm.Result.DROP) continue;
            }
            switch (r) {
                case OK:
                case DROP:
                    q.sent(batch, service);
                    break;
                case SIGNED_OUT:
                    signOut(app, service);
                    return;
                default:
                    return; // try again on the next connectivity change or song
            }
        }
    }

    private static ScrobbleLastFm.Result submit(boolean lfm, String secret, List<ScrobbleQueue.Listen> batch) {
        return lfm ? ScrobbleLastFm.scrobble(secret, batch) : ScrobbleListenBrainz.listens(secret, batch);
    }

    /** The connectivity receiver is on only while listens wait for a service that is on. */
    private static void watchNetwork(Context app) {
        boolean need = queue != null && (lastFm(app) && queue.count(ScrobbleQueue.LASTFM) > 0
                || listenBrainz(app) && queue.count(ScrobbleQueue.LISTENBRAINZ) > 0);
        PackageManager pm = app.getPackageManager();
        ComponentName cn = new ComponentName(app, ScrobbleNetReceiver.class);
        int want = need ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED : PackageManager.COMPONENT_ENABLED_STATE_DISABLED;
        if (pm.getComponentEnabledSetting(cn) != want) pm.setComponentEnabledSetting(cn, want, PackageManager.DONT_KILL_APP);
    }
}
