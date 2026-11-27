package org.bidhata.player;

import android.content.ContentUris;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.util.LruCache;
import android.widget.ImageView;

import java.io.File;
import java.io.FileOutputStream;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Covers, decoded no larger than they are shown, cropped square and kept in a small cache (4 MB).
 * One background thread: covers trickle in while scrolling instead of stalling the list.
 *
 * Look-up (CoverStore's order): a downloaded/picked cover > the file's embedded picture (pulled
 * out once and kept in CoverStore.embeddedCache; an empty file there means "has none") >
 * Android's album art. Works on Track.albumId, so a song without an album tag shows its own
 * picture and the songs of a real album share one.
 */
final class Art {

    private static final Uri ALBUM_ART = Uri.parse("content://media/external/audio/albumart");
    private static final ExecutorService worker = Executors.newSingleThreadExecutor();
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static final LruCache<String, Bitmap> cache = new LruCache<String, Bitmap>(4 * 1024 * 1024) {
        @Override protected int sizeOf(String k, Bitmap b) { return b.getByteCount(); }
    };
    /** album tracks to try for an embedded picture before giving up on the album */
    private static final int ALBUM_TRIES = 3;

    private Art() { }

    /** Shows the song's cover in v (or the placeholder), loading it in the background if needed. */
    static void into(Context c, ImageView v, Track t, int px, int placeholder) {
        into(c, v, t.albumId, t, px, placeholder);
    }

    /** Same, by cover identity (Track.albumId). */
    static void into(Context c, ImageView v, long albumId, int px, int placeholder) {
        into(c, v, albumId, null, px, placeholder);
    }

    private static void into(Context c, final ImageView v, final long albumId, final Track t, final int px,
                             final int placeholder) {
        final String key = albumId + "@" + px;
        v.setTag(key);
        Bitmap b = cache.get(key);
        if (b != null) {
            show(v, b);
            return;
        }
        // placeholder icon at its own size; real covers fill the frame
        v.setScaleType(ImageView.ScaleType.CENTER);
        v.setImageResource(placeholder);
        final Context app = c.getApplicationContext();
        worker.execute(new Runnable() {
            @Override public void run() {
                if (!key.equals(v.getTag())) return; // scrolled past before its turn
                final Bitmap got = load(app, albumId, t, px);
                if (got == null) return;
                main.post(new Runnable() {
                    @Override public void run() { if (key.equals(v.getTag())) show(v, got); }
                });
            }
        });
    }

    private static void show(ImageView v, Bitmap b) {
        v.setScaleType(ImageView.ScaleType.CENTER_CROP);
        v.setImageBitmap(b);
    }

    /** Blocking load, for the notification and lock screen. Null if there is no cover. */
    static Bitmap load(Context c, long albumId, int px) { return load(c, albumId, null, px); }

    static Bitmap load(Context c, Track t, int px) { return load(c, t.albumId, t, px); }

    private static Bitmap load(Context c, long albumId, Track t, int px) {
        String key = albumId + "@" + px;
        Bitmap hit = cache.get(key);
        if (hit != null) return hit;
        Bitmap b = find(c, albumId, t, px);
        if (b != null) cache.put(key, b);
        return b;
    }

    private static Bitmap find(Context c, long albumId, Track t, int px) {
        List<Track> candidates = Library.coverTracks(albumId);
        if (t == null && !candidates.isEmpty()) t = candidates.get(0);
        if (t == null) {
            // a song from outside the library (built elsewhere with Android's album id)
            return albumId > 0 ? android(c, albumId, px) : null;
        }
        File picked = CoverStore.downloaded(c, CoverStore.albumKey(t));
        if (picked.isFile()) {
            Bitmap b = decodeFile(picked, px);
            if (b != null) return b;
        }
        Bitmap b = embedded(c, t, px);
        // the first song of an album may lack the picture its siblings have
        for (int i = 0; b == null && i < Math.min(ALBUM_TRIES, candidates.size()); i++) {
            if (candidates.get(i) != t) b = embedded(c, candidates.get(i), px);
        }
        if (b == null && t.msAlbumId > 0) b = android(c, t.msAlbumId, px);
        return b;
    }

    /** The file's own picture, extracted once into the cache folder. */
    private static Bitmap embedded(Context c, Track t, int px) {
        File f = CoverStore.embeddedCache(c, t);
        if (!f.exists()) {
            byte[] data = null;
            try {
                data = Engine.embeddedCover(t.path);
            } catch (Throwable ignored) {
                // engine missing or file unreadable: same as no picture
            }
            File tmp = new File(f.getPath() + "." + Thread.currentThread().getId() + ".tmp");
            FileOutputStream out = null;
            try {
                out = new FileOutputStream(tmp);
                if (data != null) out.write(data);
                out.close();
                out = null;
                if (!tmp.renameTo(f)) tmp.delete();
            } catch (java.io.IOException e) {
                tmp.delete();
                // could not cache; still use what we got
                return data == null ? null : crop(decodeBytes(data, px), px);
            } finally {
                if (out != null) try { out.close(); } catch (java.io.IOException ignored) { }
            }
        }
        return f.length() > 0 ? decodeFile(f, px) : null;
    }

    private static Bitmap android(Context c, long msAlbumId, int px) {
        ParcelFileDescriptor fd = null;
        try {
            fd = c.getContentResolver().openFileDescriptor(ContentUris.withAppendedId(ALBUM_ART, msAlbumId), "r");
            if (fd == null) return null;
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFileDescriptor(fd.getFileDescriptor(), null, o);
            o.inSampleSize = sample(o, px);
            o.inJustDecodeBounds = false;
            return crop(BitmapFactory.decodeFileDescriptor(fd.getFileDescriptor(), null, o), px);
        } catch (Exception e) {
            return null;
        } finally {
            if (fd != null) try { fd.close(); } catch (java.io.IOException ignored) { }
        }
    }

    private static Bitmap decodeFile(File f, int px) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(f.getPath(), o);
        if (o.outWidth <= 0) return null;
        o.inSampleSize = sample(o, px);
        o.inJustDecodeBounds = false;
        return crop(BitmapFactory.decodeFile(f.getPath(), o), px);
    }

    private static Bitmap decodeBytes(byte[] d, int px) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(d, 0, d.length, o);
        if (o.outWidth <= 0) return null;
        o.inSampleSize = sample(o, px);
        o.inJustDecodeBounds = false;
        return BitmapFactory.decodeByteArray(d, 0, d.length, o);
    }

    /** Largest power of two that keeps the short side at or above px. */
    private static int sample(BitmapFactory.Options o, int px) {
        int s = 1;
        while (o.outWidth / (s * 2) >= px && o.outHeight / (s * 2) >= px) s *= 2;
        return s;
    }

    /**
     * Centre square at px. Video thumbnails are 16:9 and land here at 2–4x the needed size;
     * keeping only what is shown lets the 4 MB cache hold far more covers.
     */
    private static Bitmap crop(Bitmap b, int px) {
        if (b == null) return null;
        int w = b.getWidth(), h = b.getHeight(), side = Math.min(w, h);
        if (side <= px && w == h) return b;
        int out = Math.min(side, px);
        android.graphics.Matrix m = new android.graphics.Matrix();
        float scale = out / (float) side;
        m.setScale(scale, scale);
        Bitmap r = Bitmap.createBitmap(b, (w - side) / 2, (h - side) / 2, side, side, m, true);
        if (r != b) b.recycle();
        return r;
    }

    /** Files changed on disk: drop decoded covers so they are looked up again. */
    static void forget() { cache.evictAll(); }
}
