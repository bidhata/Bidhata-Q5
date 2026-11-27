package org.bidhata.player;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.SystemClock;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Finds album covers online: MusicBrainz + Cover Art Archive first (open data), then the iTunes
 * and Deezer search APIs when that finds too little. Only runs when the user asked to search.
 * Background threads only.
 */
final class CoverSearch {
    private CoverSearch() { }

    static final class Candidate {
        final String source, title, artist, thumbUrl;
        /** best first; later ones are smaller fallbacks */
        final String[] fullUrls;
        Bitmap thumb;
        Candidate(String source, String title, String artist, String thumbUrl, String... fullUrls) {
            this.source = source; this.title = title; this.artist = artist; this.thumbUrl = thumbUrl; this.fullUrls = fullUrls;
        }
    }

    interface Sink {
        /** a candidate whose thumbnail loaded */
        void found(Candidate c);
        boolean cancelled();
    }

    private static final int ENOUGH = 3, PER_SOURCE = 6, THUMB_PX = 200;
    private static final int MAX_IMAGE = 15 * 1024 * 1024;
    static final int MAX_SIDE = 800;

    // MusicBrainz allows one request per second per client
    private static final Object mbLock = new Object();
    private static long lastMb;

    /** Returns how many candidates were found. Throws when the network itself fails. */
    static int search(String artist, String album, File tmpDir, Sink sink) throws IOException {
        int found = 0;
        IOException firstError = null;
        try {
            found += musicBrainz(artist, album, tmpDir, sink);
        } catch (IOException | JSONException e) {
            firstError = e instanceof IOException ? (IOException) e : new IOException(e.getMessage());
        }
        if (found < ENOUGH && !sink.cancelled()) {
            try { found += iTunes(artist, album, tmpDir, sink); } catch (IOException | JSONException e) { if (firstError == null) firstError = asIo(e); }
        }
        if (found < ENOUGH && !sink.cancelled()) {
            try { found += deezer(artist, album, tmpDir, sink); } catch (IOException | JSONException e) { if (firstError == null) firstError = asIo(e); }
        }
        if (found == 0 && firstError != null) throw firstError;
        return found;
    }

    private static IOException asIo(Exception e) { return e instanceof IOException ? (IOException) e : new IOException(e.getMessage()); }

    private static String lucene(String s) { return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""; }

    private static int musicBrainz(String artist, String album, File tmp, Sink sink) throws IOException, JSONException {
        String q = "release:" + lucene(album) + (artist.isEmpty() ? "" : " AND artist:" + lucene(artist));
        synchronized (mbLock) {
            long wait = lastMb + 1100 - SystemClock.elapsedRealtime();
            if (wait > 0) SystemClock.sleep(wait);
            lastMb = SystemClock.elapsedRealtime();
        }
        ToolsHttp.Response r = ToolsHttp.get("https://musicbrainz.org/ws/2/release/?fmt=json&limit=15&query=" + ToolsHttp.enc(q), null);
        if (!r.ok()) throw new IOException("MusicBrainz " + r.code);
        JSONArray rel = new JSONObject(r.body).optJSONArray("releases");
        if (rel == null) return 0;
        // one cover per release group: the many pressings of an album usually share it
        Set<String> groups = new HashSet<>();
        List<Candidate> cands = new ArrayList<>();
        for (int i = 0; i < rel.length() && cands.size() < PER_SOURCE; i++) {
            JSONObject o = rel.optJSONObject(i);
            if (o == null || o.optInt("score", 100) < 60) continue;
            JSONObject rg = o.optJSONObject("release-group");
            String gid = rg != null ? rg.optString("id", "") : "";
            if (gid.isEmpty() || !groups.add(gid)) continue;
            String base = "https://coverartarchive.org/release-group/" + gid + "/front";
            cands.add(new Candidate("MusicBrainz", o.optString("title", ""), credit(o.optJSONArray("artist-credit")),
                    base + "-250", base + "-1200", base + "-500", base + "-250"));
        }
        return deliver(cands, tmp, sink);
    }

    private static String credit(JSONArray ac) {
        if (ac == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < ac.length(); i++) {
            JSONObject o = ac.optJSONObject(i);
            if (o == null) continue;
            sb.append(o.optString("name", "")).append(o.optString("joinphrase", ""));
        }
        return sb.toString();
    }

    private static int iTunes(String artist, String album, File tmp, Sink sink) throws IOException, JSONException {
        String term = (album + " " + artist).trim();
        ToolsHttp.Response r = ToolsHttp.get("https://itunes.apple.com/search?entity=album&limit=10&term=" + ToolsHttp.enc(term), null);
        if (!r.ok()) throw new IOException("iTunes " + r.code);
        JSONArray res = new JSONObject(r.body).optJSONArray("results");
        if (res == null) return 0;
        List<Candidate> cands = new ArrayList<>();
        for (int i = 0; i < res.length() && cands.size() < PER_SOURCE; i++) {
            JSONObject o = res.optJSONObject(i);
            String art = o == null ? "" : o.optString("artworkUrl100", "");
            if (!art.contains("100x100")) continue;
            cands.add(new Candidate("iTunes", o.optString("collectionName", ""), o.optString("artistName", ""),
                    art.replace("100x100", "200x200"), art.replace("100x100", "600x600"), art));
        }
        return deliver(cands, tmp, sink);
    }

    private static int deezer(String artist, String album, File tmp, Sink sink) throws IOException, JSONException {
        String q = artist.isEmpty() ? album : "artist:" + lucene(artist) + " album:" + lucene(album);
        ToolsHttp.Response r = ToolsHttp.get("https://api.deezer.com/search/album?limit=10&q=" + ToolsHttp.enc(q), null);
        if (!r.ok()) throw new IOException("Deezer " + r.code);
        JSONArray data = new JSONObject(r.body).optJSONArray("data");
        if (data == null) return 0;
        List<Candidate> cands = new ArrayList<>();
        for (int i = 0; i < data.length() && cands.size() < PER_SOURCE; i++) {
            JSONObject o = data.optJSONObject(i);
            if (o == null || o.optString("cover_xl", "").isEmpty()) continue;
            JSONObject a = o.optJSONObject("artist");
            cands.add(new Candidate("Deezer", o.optString("title", ""), a == null ? "" : a.optString("name", ""),
                    o.optString("cover_medium", o.optString("cover_xl")), o.optString("cover_xl"), o.optString("cover_big", "")));
        }
        return deliver(cands, tmp, sink);
    }

    /** Loads each thumbnail; only candidates that really have a picture reach the screen. */
    private static int deliver(List<Candidate> cands, File tmp, Sink sink) {
        int n = 0;
        File f = new File(tmp, "thumb.tmp");
        for (Candidate c : cands) {
            if (sink.cancelled()) break;
            try {
                if (!ToolsHttp.download(c.thumbUrl, f, 2 * 1024 * 1024)) continue;
                c.thumb = decode(f, THUMB_PX);
            } catch (IOException e) {
                continue;
            } finally {
                f.delete();
            }
            if (c.thumb != null) {
                sink.found(c);
                n++;
            }
        }
        return n;
    }

    /** Downloads the chosen cover (largest size that works) and stores it for the album. */
    static boolean saveCandidate(Candidate c, File tmpDir, File dest) throws IOException {
        File f = new File(tmpDir, "full.tmp");
        try {
            for (String url : c.fullUrls) {
                if (url == null || url.isEmpty()) continue;
                if (ToolsHttp.download(url, f, MAX_IMAGE) && saveScaled(f, dest)) return true;
            }
            return false;
        } finally {
            f.delete();
        }
    }

    /** Decodes an image file no larger than needed, scales it to at most 800 px and writes a JPEG (q90). */
    static boolean saveScaled(File src, File dest) throws IOException {
        Bitmap b = decode(src, MAX_SIDE);
        if (b == null) return false;
        int w = b.getWidth(), h = b.getHeight();
        float k = Math.min(1f, MAX_SIDE / (float) Math.max(w, h));
        if (k < 1f) {
            Bitmap s = Bitmap.createScaledBitmap(b, Math.max(1, Math.round(w * k)), Math.max(1, Math.round(h * k)), true);
            if (s != b) b.recycle();
            b = s;
        }
        File part = new File(dest.getPath() + ".part");
        FileOutputStream out = new FileOutputStream(part);
        try {
            if (!b.compress(Bitmap.CompressFormat.JPEG, 90, out)) throw new IOException("could not encode");
        } finally {
            out.close();
            b.recycle();
        }
        if (!part.renameTo(dest)) {
            part.delete();
            throw new IOException("could not store the cover");
        }
        return true;
    }

    /** Decodes with inSampleSize so the smaller side stays at least px (never the full original). */
    static Bitmap decode(File f, int px) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(f.getPath(), o);
        if (o.outWidth <= 0 || o.outHeight <= 0) return null;
        int sample = 1;
        while (Math.min(o.outWidth, o.outHeight) / (sample * 2) >= px) sample *= 2;
        BitmapFactory.Options d = new BitmapFactory.Options();
        d.inSampleSize = sample;
        return BitmapFactory.decodeFile(f.getPath(), d);
    }
}
