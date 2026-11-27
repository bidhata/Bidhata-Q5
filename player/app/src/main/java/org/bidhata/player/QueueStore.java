package org.bidhata.player;

import android.content.Context;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The queue survives restarts: the song list lives in a small text file (written only when the
 * list changes, off the main thread), the position in Prefs (on pause, on track change, and at
 * most once a minute while playing). Every field is stored, so reading it back needs no
 * media database query and CUE tracks keep their ranges.
 */
final class QueueStore {
    private QueueStore() { }

    static final String K_INDEX = "queue.index", K_POS = "queue.pos_ms";
    private static final Charset UTF8 = Charset.forName("UTF-8");
    private static final ExecutorService writer = Executors.newSingleThreadExecutor();

    static final class Saved {
        final List<Track> queue = new ArrayList<>();
        /** the order before shuffling, or null */
        List<Track> unshuffled;
        int index;
        long positionMs;
    }

    private static File file(Context c) { return new File(c.getFilesDir(), "queue.tsv"); }

    /** Main thread: takes copies, writes in the background. */
    static void save(Context c, List<Track> queue, List<Track> unshuffled) {
        final File f = file(c);
        final List<Track> q = new ArrayList<>(queue);
        final int[] order = new int[q.size()];
        if (unshuffled != null) {
            IdentityHashMap<Track, Integer> at = new IdentityHashMap<>();
            for (int i = 0; i < unshuffled.size(); i++) at.put(unshuffled.get(i), i);
            for (int i = 0; i < q.size(); i++) {
                Integer o = at.get(q.get(i));
                order[i] = o != null ? o : -1;
            }
        } else {
            for (int i = 0; i < order.length; i++) order[i] = -1;
        }
        writer.execute(new Runnable() {
            @Override public void run() { write(f, q, order); }
        });
    }

    static void savePosition(Context c, int index, long positionMs) {
        Prefs.get(c).edit().putInt(K_INDEX, index).putLong(K_POS, positionMs).apply();
    }

    private static void write(File f, List<Track> q, int[] order) {
        File tmp = new File(f.getPath() + ".tmp");
        try {
            Writer w = new OutputStreamWriter(new FileOutputStream(tmp), UTF8);
            try {
                w.write("v1\n");
                StringBuilder b = new StringBuilder(256);
                for (int i = 0; i < q.size(); i++) {
                    Track t = q.get(i);
                    Cue.Range r = Cue.range(t);
                    b.setLength(0);
                    b.append(order[i]).append('\t').append(t.id).append('\t').append(clean(t.path)).append('\t')
                            .append(clean(t.title)).append('\t').append(clean(t.artist)).append('\t')
                            .append(clean(t.album)).append('\t').append(t.albumId).append('\t').append(t.durationMs);
                    if (r != null) {
                        b.append('\t').append(clean(r.cuePath)).append('\t').append(r.number)
                                .append('\t').append(r.startSec).append('\t').append(r.endSec);
                    }
                    w.write(b.append('\n').toString());
                }
            } finally {
                w.close();
            }
            if (!tmp.renameTo(f)) Log.w(PlaybackService.TAG, "queue not saved");
        } catch (IOException e) {
            Log.w(PlaybackService.TAG, "queue save: " + e);
        }
    }

    private static String clean(String s) {
        return s == null ? "" : s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ');
    }

    /** Background thread. Null when nothing was saved. */
    static Saved load(Context c) {
        File f = file(c);
        if (!f.isFile()) return null;
        Saved s = new Saved();
        List<Integer> order = new ArrayList<>();
        try {
            BufferedReader in = new BufferedReader(new InputStreamReader(new FileInputStream(f), UTF8));
            try {
                if (!"v1".equals(in.readLine())) return null;
                String line;
                while ((line = in.readLine()) != null) {
                    String[] p = line.split("\t", -1);
                    if (p.length < 8) continue;
                    long id = Long.parseLong(p[1]);
                    Track t = Tracks.make(id, p[2], p[3], p[4], p[5], Long.parseLong(p[6]), Long.parseLong(p[7]));
                    if (p.length >= 12) {
                        Cue.register(id, new Cue.Range(p[8], Integer.parseInt(p[9]),
                                Double.parseDouble(p[10]), Double.parseDouble(p[11])));
                    }
                    s.queue.add(t);
                    order.add(Integer.parseInt(p[0]));
                }
            } finally {
                in.close();
            }
        } catch (IOException | RuntimeException e) {
            Log.w(PlaybackService.TAG, "queue restore: " + e);
            return null;
        }
        if (s.queue.isEmpty()) return null;
        // rebuild the unshuffled order from the saved positions
        boolean shuffled = !order.isEmpty() && order.get(0) >= 0;
        if (shuffled) {
            Track[] orig = new Track[s.queue.size()];
            List<Track> extra = new ArrayList<>();
            for (int i = 0; i < s.queue.size(); i++) {
                int o = order.get(i);
                if (o >= 0 && o < orig.length && orig[o] == null) orig[o] = s.queue.get(i);
                else extra.add(s.queue.get(i));
            }
            s.unshuffled = new ArrayList<>();
            for (Track t : orig) if (t != null) s.unshuffled.add(t);
            s.unshuffled.addAll(extra);
        }
        Map<String, ?> prefs = Prefs.get(c).getAll();
        Object i = prefs.get(K_INDEX), pos = prefs.get(K_POS);
        s.index = i instanceof Integer ? Math.max(0, Math.min((Integer) i, s.queue.size() - 1)) : 0;
        s.positionMs = pos instanceof Long ? Math.max(0, (Long) pos) : 0;
        return s;
    }
}
