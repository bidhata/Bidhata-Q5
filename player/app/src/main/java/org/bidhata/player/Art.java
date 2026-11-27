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

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Album covers, decoded no larger than they are shown and kept in a small cache (4 MB).
 * One background thread: covers trickle in while scrolling instead of stalling the list.
 */
final class Art {

    private static final Uri ALBUM_ART = Uri.parse("content://media/external/audio/albumart");
    private static final ExecutorService worker = Executors.newSingleThreadExecutor();
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static final LruCache<String, Bitmap> cache = new LruCache<String, Bitmap>(4 * 1024 * 1024) {
        @Override protected int sizeOf(String k, Bitmap b) { return b.getByteCount(); }
    };

    private Art() { }

    /** Shows the album's cover in v (or the placeholder), loading it in the background if needed. */
    static void into(final Context c, final ImageView v, final long albumId, final int px, final int placeholder) {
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
                final Bitmap got = load(app, albumId, px);
                if (got == null) return;
                cache.put(key, got);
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

    /** Blocking load, for the notification and lock screen. Null if the album has no cover. */
    static Bitmap load(Context c, long albumId, int px) {
        String key = albumId + "@" + px;
        Bitmap hit = cache.get(key);
        if (hit != null) return hit;
        ParcelFileDescriptor fd = null;
        try {
            fd = c.getContentResolver().openFileDescriptor(ContentUris.withAppendedId(ALBUM_ART, albumId), "r");
            if (fd == null) return null;
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFileDescriptor(fd.getFileDescriptor(), null, o);
            int sample = 1;
            while (o.outWidth / (sample * 2) >= px && o.outHeight / (sample * 2) >= px) sample *= 2;
            o = new BitmapFactory.Options();
            o.inSampleSize = sample;
            Bitmap b = BitmapFactory.decodeFileDescriptor(fd.getFileDescriptor(), null, o);
            if (b != null) cache.put(key, b);
            return b;
        } catch (Exception e) {
            return null;
        } finally {
            if (fd != null) try { fd.close(); } catch (java.io.IOException ignored) { }
        }
    }
}
