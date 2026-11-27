package org.bidhata.player;

import android.content.Context;
import android.os.Process;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;

/**
 * Song waveforms for the seek bar. Working one out decodes the whole file, so it runs on one
 * low-priority thread, one song at a time, and the result is kept on disk per file.
 */
final class Waveform {
    private Waveform() { }

    static final String PREF = "np.waveform";
    static final int PEAKS = 160;

    interface Callback { void done(String path, float[] peaks); }

    private static final Object lock = new Object();
    private static Thread worker;
    private static String wanted;      // the latest song asked for; older requests are dropped
    private static Callback wantedCb;

    /** Cached peaks, or null (not worked out yet, or the format cannot be analysed). Cheap. */
    static float[] cached(Context c, String path) {
        File f = file(c, path);
        if (f == null || !f.isFile()) return null;
        try (DataInputStream in = new DataInputStream(new FileInputStream(f))) {
            int n = in.readInt();
            if (n <= 0 || n > 4096) return null;
            float[] p = new float[n];
            for (int i = 0; i < n; i++) p[i] = in.readFloat();
            return p;
        } catch (Exception e) {
            return null;
        }
    }

    /** True when an earlier analysis already failed for this exact file. */
    static boolean failed(Context c, String path) {
        File f = file(c, path);
        return f != null && new File(f.getPath() + ".none").isFile();
    }

    /** Works the waveform out in the background; cb runs on that thread. Replaces an earlier request. */
    static void request(Context c, String path, Callback cb) {
        final Context app = c.getApplicationContext();
        synchronized (lock) {
            wanted = path;
            wantedCb = cb;
            if (worker != null) return; // it picks the new request up when the current one ends
            worker = new Thread(new Runnable() {
                @Override public void run() {
                    Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
                    while (true) {
                        String p;
                        Callback k;
                        synchronized (lock) {
                            p = wanted;
                            k = wantedCb;
                            wanted = null;
                            wantedCb = null;
                            if (p == null) { worker = null; return; }
                        }
                        float[] peaks = cached(app, p);
                        if (peaks == null && !failed(app, p)) peaks = analyse(app, p);
                        if (k != null) k.done(p, peaks);
                    }
                }
            }, "waveform");
            worker.start();
        }
    }

    /** Forget a pending request (the screen went away); a running decode finishes and is kept. */
    static void cancel() {
        synchronized (lock) {
            wanted = null;
            wantedCb = null;
        }
    }

    private static float[] analyse(Context c, String path) {
        File out = file(c, path);
        if (out == null) return null;
        float[] p = null;
        try {
            String json = Engine.analyze(path, PEAKS);
            if (json != null) {
                JSONArray a = new JSONObject(json).getJSONArray("peaks");
                if (a.length() > 0) {
                    p = new float[a.length()];
                    for (int i = 0; i < p.length; i++) p[i] = (float) a.optDouble(i, 0);
                }
            }
        } catch (Throwable ignored) { }
        try {
            if (p == null) {
                new FileOutputStream(out.getPath() + ".none").close();
                return null;
            }
            try (DataOutputStream o = new DataOutputStream(new FileOutputStream(out))) {
                o.writeInt(p.length);
                for (float v : p) o.writeFloat(v);
            }
        } catch (Exception ignored) { }
        return p;
    }

    /** Named after the path, size and date, so an edited file gets a fresh waveform. */
    private static File file(Context c, String path) {
        File src = new File(path);
        if (!src.isFile()) return null;
        File d = new File(c.getFilesDir(), "waveform");
        d.mkdirs();
        String prefix = CoverStore.safe(path) + "_";
        File want = new File(d, prefix + src.length() + "_" + (src.lastModified() / 1000) + ".pk");
        // the file was edited since: its old waveform is useless
        File[] old = d.listFiles();
        if (old != null) for (File f : old) if (f.getName().startsWith(prefix) && !f.equals(want)) f.delete();
        return want;
    }
}
