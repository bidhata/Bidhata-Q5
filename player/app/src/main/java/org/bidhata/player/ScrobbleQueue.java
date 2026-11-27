package org.bidhata.player;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * Listens waiting to be sent, kept in a small JSON file so nothing is lost while offline.
 * Each entry remembers which services still need it. Only Scrobbler's worker thread uses this.
 */
final class ScrobbleQueue {

    static final String LASTFM = "lfm", LISTENBRAINZ = "lb";
    /** at 4 minutes a song this is weeks of offline listening; the oldest go first beyond it */
    private static final int MAX = 3000;

    static final class Listen {
        String artist, title, album;
        long durationS, startedAt;
        boolean lfm, lb;

        JSONObject json() throws JSONException {
            return new JSONObject().put("artist", artist).put("title", title).put("album", album)
                    .put("dur", durationS).put("ts", startedAt).put(LASTFM, lfm).put(LISTENBRAINZ, lb);
        }

        static Listen from(JSONObject o) {
            Listen l = new Listen();
            l.artist = Tools.str(o, "artist");
            l.title = Tools.str(o, "title");
            l.album = Tools.str(o, "album");
            l.durationS = o.optLong("dur");
            l.startedAt = o.optLong("ts");
            l.lfm = o.optBoolean(LASTFM);
            l.lb = o.optBoolean(LISTENBRAINZ);
            return l;
        }

        boolean wants(String service) { return LASTFM.equals(service) ? lfm : lb; }
        void sent(String service) { if (LASTFM.equals(service)) lfm = false; else lb = false; }
    }

    private final File file;
    private List<Listen> items;

    ScrobbleQueue(Context c) { file = new File(c.getFilesDir(), "scrobble_queue.json"); }

    List<Listen> items() {
        if (items == null) items = read();
        return items;
    }

    void add(Listen l) {
        items().add(l);
        while (items.size() > MAX) items.remove(0);
        save();
    }

    /** the next entries one service still needs, oldest first */
    List<Listen> pending(String service, int max) {
        List<Listen> out = new ArrayList<>();
        for (Listen l : items()) {
            if (l.wants(service)) out.add(l);
            if (out.size() == max) break;
        }
        return out;
    }

    int count(String service) {
        int n = 0;
        for (Listen l : items()) if (l.wants(service)) n++;
        return n;
    }

    /** marks these as done for a service, drops entries nobody needs and saves */
    void sent(List<Listen> done, String service) {
        for (Listen l : done) l.sent(service);
        compact();
    }

    /** forget a service entirely (after signing out): its listens are never sent later */
    void drop(String service) {
        for (Listen l : items()) l.sent(service);
        compact();
    }

    int size() { return items().size(); }

    private void compact() {
        for (Iterator<Listen> it = items().iterator(); it.hasNext(); ) {
            Listen l = it.next();
            if (!l.lfm && !l.lb) it.remove();
        }
        save();
    }

    private List<Listen> read() {
        List<Listen> out = new ArrayList<>();
        if (!file.exists()) return out;
        try {
            JSONArray a = new JSONArray(new String(ToolsHttp.readAll(new FileInputStream(file), 8 * 1024 * 1024), "UTF-8"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o != null) out.add(Listen.from(o));
            }
        } catch (IOException | JSONException e) {
            // a damaged queue is not worth crashing over; start fresh
        }
        return out;
    }

    private void save() {
        if (items.isEmpty()) {
            file.delete();
            return;
        }
        File part = new File(file.getPath() + ".part");
        try {
            JSONArray a = new JSONArray();
            for (Listen l : items) a.put(l.json());
            FileOutputStream out = new FileOutputStream(part);
            try {
                out.write(a.toString().getBytes("UTF-8"));
                out.getFD().sync();
            } finally {
                out.close();
            }
            if (!part.renameTo(file)) part.delete();
        } catch (IOException | JSONException e) {
            part.delete();
        }
    }
}
