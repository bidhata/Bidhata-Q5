package org.bidhata.player;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.Process;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Measures loudness and writes ReplayGain 2.0 tags, one file after another on a low-priority
 * thread, with a progress notification. The engine decodes each whole file, which takes a while
 * on this CPU, so the scan only runs when asked, holds a wake lock only while it works, and
 * stops by itself when the battery drops below 20% off the charger.
 *
 *   track gain = -18 LUFS - track loudness           (ReplayGain 2.0 reference level)
 *   track peak = 10^(true peak dB / 20)              (linear, 1.0 = full scale)
 *   album loudness = 10·log10( Σ dᵢ·10^(Lᵢ/10) / Σ dᵢ )   (dᵢ = duration, Lᵢ = track LUFS)
 *     i.e. the energy mean of the tracks, weighted by length, which is what measuring the
 *     album as one long file would give (apart from gating at the track edges)
 *   album gain = -18 - album loudness,  album peak = the loudest track peak
 *
 * Album values are written only for songs with a real album tag (untagged downloads are filed
 * under their folder, which is no album), and only when every song of the album was measured.
 */
public class ReplayGainScanService extends Service {

    static final String ACTION_START = "org.bidhata.player.RG_START", ACTION_CANCEL = "org.bidhata.player.RG_CANCEL";
    static final String EXTRA_KIND = "kind", EXTRA_KEY = "key", EXTRA_RESCAN = "rescan";
    /** EXTRA_KIND value for the whole library; otherwise a ToolsPickActivity kind */
    static final int ALL = 0;
    private static final double REFERENCE_LUFS = -18;
    private static final int NOTE_ID = 0x5267, DONE_ID = 0x5268;
    private static final int MIN_BATTERY = 20;

    /** One line of the summary. */
    static final class Result {
        final String path;
        double lufs = Double.NaN, peakDb = Double.NaN, gain = Double.NaN;
        boolean clipping;
        /** null = measured and written */
        String note;
        int state; // 0 written, 1 skipped, 2 failed
        Result(String path) { this.path = path; }
    }

    interface Listener { void onScanChanged(); }

    // shared with the screen; written by the worker, read on the main thread
    private static volatile boolean running, cancel;
    private static volatile int done, total;
    private static volatile String currentName = "", stopReason;
    private static final List<Result> results = Collections.synchronizedList(new ArrayList<Result>());
    private static Listener listener;
    private static final Handler main = new Handler(Looper.getMainLooper());

    static boolean running() { return running; }
    static int done() { return done; }
    static int total() { return total; }
    static String currentName() { return currentName; }
    /** why the last scan ended early (cancelled, battery), or null */
    static String stopReason() { return stopReason; }
    static List<Result> results() { synchronized (results) { return new ArrayList<>(results); } }
    static void setListener(Listener l) { listener = l; }

    static void start(Context c, int kind, String key, boolean rescan) {
        c.startService(new Intent(c, ReplayGainScanService.class).setAction(ACTION_START)
                .putExtra(EXTRA_KIND, kind).putExtra(EXTRA_KEY, key).putExtra(EXTRA_RESCAN, rescan));
    }

    static void cancel(Context c) {
        c.startService(new Intent(c, ReplayGainScanService.class).setAction(ACTION_CANCEL));
    }

    private PowerManager.WakeLock wake;
    private NotificationManager nm;
    private long lastNote;

    @Override public IBinder onBind(Intent i) { return null; }

    @Override
    public int onStartCommand(Intent i, int flags, int startId) {
        String a = i == null ? null : i.getAction();
        if (ACTION_CANCEL.equals(a)) {
            cancel = true;
            if (!running) stopSelf();
            changed();
        } else if (ACTION_START.equals(a) && !running) {
            running = true;
            cancel = false;
            stopReason = null;
            done = 0;
            total = 0;
            currentName = "";
            results.clear();
            nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            nm.cancel(DONE_ID);
            startForeground(NOTE_ID, note(getString(R.string.tools_rg_preparing), 0, 0, true));
            final int kind = i.getIntExtra(EXTRA_KIND, ALL);
            final String key = i.getStringExtra(EXTRA_KEY);
            final boolean rescan = i.getBooleanExtra(EXTRA_RESCAN, false);
            new Thread(new Runnable() {
                @Override public void run() { work(kind, key, rescan); }
            }, "rg-scan").start();
            changed();
        } else if (!running) {
            stopSelf();
        }
        // a scan is only ever started by the user: never restart one on our own
        return START_NOT_STICKY;
    }

    private static void changed() {
        main.post(new Runnable() {
            @Override public void run() { if (listener != null) listener.onScanChanged(); }
        });
    }

    // ---- the work ----

    private void work(int kind, String key, boolean rescan) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "BidhataPlayer:rg-scan");
        wake.setReferenceCounted(false);
        wake.acquire();
        try {
            if (Library.songs().isEmpty()) Library.load(getApplicationContext());
            List<Track> tracks = kind == ALL ? new ArrayList<>(Library.songs()) : ToolsPickActivity.resolve(kind, key);
            // CUE tracks share one audio file: measure and tag that file once
            java.util.Set<String> seen = new java.util.HashSet<>();
            for (java.util.Iterator<Track> it = tracks.iterator(); it.hasNext(); ) {
                if (!seen.add(it.next().path)) it.remove();
            }
            total = tracks.size();
            Map<String, List<Track>> albums = new LinkedHashMap<>();
            for (Track t : tracks) {
                String k = CoverStore.albumKey(t);
                List<Track> l = albums.get(k);
                if (l == null) albums.put(k, l = new ArrayList<>());
                l.add(t);
            }
            List<Object[]> deferred = new ArrayList<>();
            for (List<Track> album : albums.values()) {
                if (stopping()) break;
                scanAlbum(album, rescan, deferred);
            }
            // songs that were playing when their turn came: one more try at the end
            for (Object[] d : deferred) {
                Result r = (Result) d[1];
                if (isPlaying(r.path)) continue;
                String err = Engine.writeReplayGain(r.path, (double[]) d[0]);
                r.state = err == null ? 0 : 2;
                r.note = err;
            }
        } catch (RuntimeException e) {
            stopReason = getString(R.string.tools_rg_crashed, String.valueOf(e.getMessage()));
        } finally {
            wake.release();
            running = false;
            saveSummary();
            finished();
            changed();
            stopSelf();
        }
    }

    private boolean stopping() {
        if (cancel) {
            if (stopReason == null) stopReason = getString(R.string.tools_rg_cancelled);
            return true;
        }
        Intent bat = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (bat != null) {
            int level = bat.getIntExtra(BatteryManager.EXTRA_LEVEL, 100), scale = bat.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
            boolean plugged = bat.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0;
            if (!plugged && scale > 0 && level * 100 / scale < MIN_BATTERY) {
                stopReason = getString(R.string.tools_rg_battery, MIN_BATTERY);
                return true;
            }
        }
        return false;
    }

    private void scanAlbum(List<Track> album, boolean rescan, List<Object[]> deferred) {
        Track first = album.get(0);
        boolean realAlbum = !first.album.isEmpty() && !first.album.equals(new File(first.folder()).getName());
        if (!realAlbum && album.size() > 1) {
            // untagged songs of a folder are no album: each is measured and written on its own,
            // so a cancel keeps what is done and a new file doesn't re-scan its neighbours
            for (Track t : album) {
                if (stopping()) return;
                scanAlbum(Collections.singletonList(t), rescan, deferred);
            }
            return;
        }

        if (!rescan) {
            boolean tagged = true;
            for (Track t : album) {
                double[] rg = Engine.readReplayGain(t.path);
                if (rg == null || Double.isNaN(rg[0]) || (realAlbum && Double.isNaN(rg[2]))) { tagged = false; break; }
            }
            if (tagged) {
                for (Track t : album) {
                    Result r = new Result(t.path);
                    r.state = 1;
                    r.note = getString(R.string.tools_rg_has_tags);
                    results.add(r);
                    done++;
                }
                progress();
                return;
            }
        }

        // measure every song of the album: the album value needs all of them
        Result[] rs = new Result[album.size()];
        boolean complete = true;
        double energy = 0, weight = 0, albumPeak = 0;
        for (int i = 0; i < album.size(); i++) {
            Track t = album.get(i);
            Result r = rs[i] = new Result(t.path);
            if (stopping()) {
                // the album is incomplete: write nothing for it
                for (int j = 0; j <= i; j++) { rs[j].state = 1; rs[j].note = stopReason; }
                for (int j = 0; j <= i; j++) results.add(rs[j]);
                return;
            }
            currentName = t.title;
            progress();
            JSONObject a = null;
            try {
                String json = Engine.analyze(t.path, 0);
                a = json == null ? null : new JSONObject(json);
            } catch (JSONException ignored) { }
            if (a == null || a.isNull("lufs") || a.isNull("truePeakDb") || Double.isInfinite(a.optDouble("lufs"))) {
                r.state = 2;
                r.note = getString(R.string.tools_rg_unmeasured);
                complete = false;
            } else {
                r.lufs = a.optDouble("lufs");
                r.peakDb = a.optDouble("truePeakDb");
                r.clipping = a.optBoolean("clipping");
                r.gain = REFERENCE_LUFS - r.lufs;
                double d = Math.max(1, t.durationMs);
                energy += d * Math.pow(10, r.lufs / 10);
                weight += d;
                albumPeak = Math.max(albumPeak, Math.pow(10, r.peakDb / 20));
            }
            done++;
        }

        double albumGain = Double.NaN, peak = Double.NaN;
        if (realAlbum && complete && weight > 0) {
            albumGain = REFERENCE_LUFS - 10 * Math.log10(energy / weight);
            peak = albumPeak;
        }
        for (Result r : rs) {
            if (r.state == 2) { results.add(r); continue; }
            double[] v = { r.gain, Math.pow(10, r.peakDb / 20), albumGain, peak };
            if (isPlaying(r.path)) {
                r.state = 1;
                r.note = getString(R.string.tools_rg_playing);
                deferred.add(new Object[] { v, r });
            } else {
                String err = Engine.writeReplayGain(r.path, v);
                if (err != null) { r.state = 2; r.note = err; }
            }
            results.add(r);
        }
        progress();
    }

    /** Writing tags rewrites the file; leave the song that is playing alone. */
    private static boolean isPlaying(final String path) {
        final boolean[] out = new boolean[1];
        final CountDownLatch l = new CountDownLatch(1);
        main.post(new Runnable() {
            @Override public void run() {
                out[0] = path.equals(Tools.playingPath());
                l.countDown();
            }
        });
        try { l.await(2, TimeUnit.SECONDS); } catch (InterruptedException ignored) { }
        return out[0];
    }

    // ---- notification and summary ----

    private void progress() {
        changed();
        long now = android.os.SystemClock.elapsedRealtime();
        if (now - lastNote < 1000) return;
        lastNote = now;
        nm.notify(NOTE_ID, note(getString(R.string.tools_rg_progress, Math.min(done + 1, total), total), done, total, true));
    }

    private void finished() {
        stopForeground(true);
        int ok = 0, skipped = 0, failed = 0;
        for (Result r : results()) { if (r.state == 0) ok++; else if (r.state == 1) skipped++; else failed++; }
        String text = getString(R.string.tools_rg_summary, ok, skipped, failed);
        if (stopReason != null) text = stopReason + " · " + text;
        // its own id: stopForeground's removal of the progress one may land after this
        nm.notify(DONE_ID, note(text, 0, 0, false));
    }

    private Notification note(String text, int value, int max, boolean ongoing) {
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, ReplayGainScanActivity.class), 0);
        Notification.Builder b = new Notification.Builder(this)
                .setSmallIcon(R.drawable.tools_ic_notify)
                .setContentTitle(getString(ongoing ? R.string.tools_rg_scanning : R.string.tools_rg_done))
                .setContentText(text)
                .setContentIntent(open)
                .setColor(getColor(R.color.accent))
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setOngoing(ongoing)
                .setAutoCancel(!ongoing);
        if (ongoing) {
            b.setProgress(max, value, max == 0);
            b.addAction(R.drawable.tools_ic_close, getString(R.string.tools_cancel),
                    PendingIntent.getService(this, 1, new Intent(this, ReplayGainScanService.class).setAction(ACTION_CANCEL), 0));
        }
        return b.build();
    }

    /** The last summary, so it can still be read after the app was closed. */
    private void saveSummary() {
        JSONArray arr = new JSONArray();
        try {
            for (Result r : results()) {
                arr.put(new JSONObject().put("path", r.path).put("state", r.state).put("note", r.note == null ? "" : r.note)
                        .put("lufs", nan(r.lufs)).put("peak", nan(r.peakDb)).put("gain", nan(r.gain)).put("clip", r.clipping));
            }
            JSONObject o = new JSONObject().put("results", arr).put("stop", stopReason == null ? "" : stopReason);
            FileOutputStream out = new FileOutputStream(summaryFile(this));
            try { out.write(o.toString().getBytes("UTF-8")); } finally { out.close(); }
        } catch (JSONException | IOException ignored) { }
    }

    private static Object nan(double d) { return Double.isNaN(d) ? JSONObject.NULL : d; }

    static File summaryFile(Context c) { return new File(c.getFilesDir(), "rg_last_scan.json"); }

    /** Loads the saved summary when this process did not run the scan itself. */
    static void loadSummary(Context c) {
        if (running || !results.isEmpty()) return;
        try {
            File f = summaryFile(c);
            if (!f.exists()) return;
            JSONObject o = new JSONObject(new String(ToolsHttp.readAll(new java.io.FileInputStream(f), 4 * 1024 * 1024), "UTF-8"));
            JSONArray arr = o.optJSONArray("results");
            for (int i = 0; arr != null && i < arr.length(); i++) {
                JSONObject j = arr.getJSONObject(i);
                Result r = new Result(j.getString("path"));
                r.state = j.optInt("state");
                r.note = Tools.str(j, "note").isEmpty() ? null : j.optString("note");
                r.lufs = j.isNull("lufs") ? Double.NaN : j.optDouble("lufs");
                r.peakDb = j.isNull("peak") ? Double.NaN : j.optDouble("peak");
                r.gain = j.isNull("gain") ? Double.NaN : j.optDouble("gain");
                r.clipping = j.optBoolean("clip");
                results.add(r);
            }
            String stop = Tools.str(o, "stop");
            stopReason = stop.isEmpty() ? null : stop;
        } catch (JSONException | IOException ignored) { }
    }
}
