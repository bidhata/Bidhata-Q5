package org.bidhata.pdf;

import android.content.Context;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.Process;
import android.provider.OpenableColumns;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.util.Log;
import android.util.SparseArray;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * One open PDF. PdfRenderer is not thread safe and allows one open page at a time, so it lives
 * on a single render thread and nothing else touches it. Rendered pages are kept for the
 * current page and its two neighbours only (three screen-sized ARGB bitmaps, ~1.4 MB each on
 * the Q5); the zoomed page is rendered on request and handed over, not cached.
 */
final class PdfDoc {

    private static final String TAG = "BidhataPdf";

    static final int FIT_PAGE = 0;
    static final int FIT_WIDTH = 1;

    /** A pipe or socket from some app gets copied to the cache; stop at this size. */
    private static final long MAX_COPY = 64L << 20;
    /** Fit width: never render a page taller than this many screens. */
    private static final int MAX_SCREENS_TALL = 3;
    /** The zoomed page: about 8 MB of ARGB at most. */
    private static final int MAX_ZOOM_PIXELS = 2 * 1024 * 1024;

    interface Listener {
        /** reopen: the uri to keep in the recent list (a plain file path when one was found). */
        void onOpened(int pageCount, int startPage, String title, String key, String reopen, boolean copied);
        void onFailed(int messageRes);
        void onPageReady(int index);
        void onZoomReady(int index, Bitmap bitmap);
    }

    private final Context ctx;
    private final Listener listener;
    private final HandlerThread thread;
    private final Handler worker;
    private final Handler ui = new Handler(Looper.getMainLooper());

    // render thread only
    private PdfRenderer renderer;
    private ParcelFileDescriptor pfd;

    // the reference page size in points (first page shown); decides the curl page shape
    private volatile int refW, refH;
    // the text area shared by the whole book, as fractions of the page (0..1); full page when off
    private volatile float cropL, cropT, cropR = 1f, cropB = 1f;
    private volatile float autoL, autoT, autoR = 1f, autoB = 1f;
    private volatile boolean cropOn = true;
    private volatile float zoomLevel = 2f;
    private volatile int count;

    private final Object lock = new Object();
    // guarded by lock
    private final SparseArray<Bitmap> cache = new SparseArray<Bitmap>(3);
    private int center = -1;
    private int direction = 1;
    private int gen;
    private int mode = FIT_PAGE;
    private int boxW, boxH;
    private boolean paused = true;
    private boolean pumpQueued;
    private int zoomToken;

    PdfDoc(Context c, Listener l) {
        ctx = c.getApplicationContext();
        listener = l;
        thread = new HandlerThread("pdf-render", Process.THREAD_PRIORITY_DISPLAY);
        thread.start();
        worker = new Handler(thread.getLooper());
    }

    int pageCount() {
        return count;
    }

    // ---- called from the UI thread ----

    void open(final Uri uri) {
        worker.post(new Runnable() {
            @Override public void run() { doOpen(uri); }
        });
    }

    /** How pages are laid out: fit page into the box, or fit its width. Drops the cache. */
    void setLayout(int newMode, int w, int h) {
        synchronized (lock) {
            if (newMode == mode && w == boxW && h == boxH) return;
            mode = newMode;
            boxW = w;
            boxH = h;
            gen++;
            cache.clear();
            queuePumpLocked();
        }
    }

    /** Crop the blank margins (on by default) — the same area on every page, so text size stays put. */
    void setCrop(boolean on) {
        synchronized (lock) {
            if (on == cropOn) return;
            cropOn = on;
            applyCropLocked();
            gen++;
            cache.clear();
            queuePumpLocked();
        }
    }

    private void applyCropLocked() {
        if (cropOn) { cropL = autoL; cropT = autoT; cropR = autoR; cropB = autoB; }
        else { cropL = 0f; cropT = 0f; cropR = 1f; cropB = 1f; }
    }

    void setZoomLevel(float z) {
        zoomLevel = z;
    }

    /**
     * Finds the area the text uses: a few pages spread through the book (past the front matter)
     * rendered tiny, the box around their dark pixels joined, plus a little air. Worker thread.
     */
    private void detectCrop(int n) {
        float l = 1f, t = 1f, r = 0f, b = 0f;
        int found = 0;
        float[] spots = n > 8 ? new float[] {0.15f, 0.35f, 0.5f, 0.65f, 0.85f} : new float[] {0f, 0.5f, 1f};
        for (float f : spots) {
            int i = Math.min(n - 1, Math.round((n - 1) * f));
            PdfRenderer.Page p = null;
            try {
                p = renderer.openPage(i);
                int pw = Math.max(1, p.getWidth()), ph = Math.max(1, p.getHeight());
                int bw = 160, bh = Math.max(1, Math.round(160f * ph / pw));
                Bitmap bm = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
                bm.eraseColor(Color.WHITE);
                Matrix mx = new Matrix();
                mx.setScale(bw / (float) pw, bh / (float) ph);
                p.render(bm, null, mx, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                int[] px = new int[bw * bh];
                bm.getPixels(px, 0, bw, 0, 0, bw, bh);
                bm.recycle();
                int x0 = bw, y0 = bh, x1 = -1, y1 = -1;
                for (int y = 0; y < bh; y++) {
                    for (int x = 0; x < bw; x++) {
                        int c = px[y * bw + x];
                        int lum = (Color.red(c) * 3 + Color.green(c) * 6 + Color.blue(c)) / 10;
                        if (lum < 160) {
                            if (x < x0) x0 = x;
                            if (x > x1) x1 = x;
                            if (y < y0) y0 = y;
                            if (y > y1) y1 = y;
                        }
                    }
                }
                if (x1 < 0) continue;  // a blank page says nothing
                found++;
                l = Math.min(l, x0 / (float) bw);
                t = Math.min(t, y0 / (float) bh);
                r = Math.max(r, (x1 + 1) / (float) bw);
                b = Math.max(b, (y1 + 1) / (float) bh);
            } catch (RuntimeException e) {
                // a page that won't render just doesn't vote
            } finally {
                if (p != null) {
                    try { p.close(); } catch (RuntimeException ignored) { }
                }
            }
        }
        float pad = 0.02f;
        l = Math.max(0f, l - pad); t = Math.max(0f, t - pad);
        r = Math.min(1f, r + pad); b = Math.min(1f, b + pad);
        // nothing found, or barely any margin: leave the page as it is
        if (found == 0 || r <= l || b <= t || (r - l) * (b - t) > 0.92f) {
            l = 0f; t = 0f; r = 1f; b = 1f;
        }
        synchronized (lock) {
            autoL = l; autoT = t; autoR = r; autoB = b;
            applyCropLocked();
        }
        Log.d(TAG, "text area " + l + "," + t + " - " + r + "," + b + " from " + found + " pages");
    }

    /** Size of a fit-page bitmap in the current box: every page is rendered into this. */
    int[] fitPageSize(int w, int h) {
        int pw = Math.round(refW * (cropR - cropL)), ph = Math.round(refH * (cropB - cropT));
        if (pw <= 0 || ph <= 0) return new int[] {w, h};
        float s = Math.min(w / (float) pw, h / (float) ph);
        return new int[] {Math.max(1, Math.round(pw * s)), Math.max(1, Math.round(ph * s))};
    }

    /** The page being read. Keeps it and its neighbours, drops the rest, renders what's missing. */
    void setCenter(int c) {
        synchronized (lock) {
            if (center >= 0 && c != center) direction = c > center ? 1 : -1;
            center = c;
            for (int i = cache.size() - 1; i >= 0; i--) {
                if (Math.abs(cache.keyAt(i) - c) > 1) cache.removeAt(i);
            }
            queuePumpLocked();
        }
    }

    /** A rendered page, or null if it isn't ready. Safe from any thread (the GL thread asks). */
    Bitmap get(int index) {
        synchronized (lock) {
            return cache.get(index);
        }
    }

    /** Stops prefetching while the reader isn't visible; whatever is rendering finishes. */
    void pause() {
        synchronized (lock) {
            paused = true;
            zoomToken++;
        }
    }

    void resume() {
        synchronized (lock) {
            paused = false;
            queuePumpLocked();
        }
    }

    /** Renders one page at about twice the current size; answer comes through onZoomReady. */
    void requestZoom(final int index) {
        final int token, g, m, w, h;
        synchronized (lock) {
            token = ++zoomToken;
            g = gen;
            m = mode;
            w = boxW;
            h = boxH;
        }
        worker.postAtFrontOfQueue(new Runnable() {
            @Override public void run() {
                synchronized (lock) {
                    if (token != zoomToken || g != gen) return;
                }
                final Bitmap b = render(index, m, w, h, zoomLevel);
                if (b == null) return;
                ui.post(new Runnable() {
                    @Override public void run() {
                        boolean current;
                        synchronized (lock) {
                            current = token == zoomToken;
                        }
                        if (current) listener.onZoomReady(index, b);
                    }
                });
            }
        });
    }

    void cancelZoom() {
        synchronized (lock) {
            zoomToken++;
        }
    }

    void close() {
        synchronized (lock) {
            paused = true;
            cache.clear();
        }
        worker.removeCallbacksAndMessages(null);
        worker.post(new Runnable() {
            @Override public void run() {
                closeRenderer();
                thread.quit();
            }
        });
    }

    // ---- render thread ----

    private void queuePumpLocked() {
        if (pumpQueued || paused) return;
        pumpQueued = true;
        worker.post(pump);
    }

    /** Renders the most wanted missing page (current, then the way we're reading, then back). */
    private final Runnable pump = new Runnable() {
        @Override public void run() {
            final int index, g, m, w, h;
            synchronized (lock) {
                pumpQueued = false;
                if (paused || renderer == null || center < 0 || boxW <= 0 || boxH <= 0) return;
                int[] order = {center, center + direction, center - direction};
                int pick = -1;
                for (int i : order) {
                    if (i >= 0 && i < count && cache.get(i) == null) { pick = i; break; }
                }
                if (pick < 0) return;
                index = pick;
                g = gen;
                m = mode;
                w = boxW;
                h = boxH;
            }
            Bitmap b = render(index, m, w, h, 1f);
            if (b == null) b = failedPage(m == FIT_PAGE ? fitPageSize(w, h) : new int[] {w, h});
            boolean kept = false;
            synchronized (lock) {
                if (b == null) {
                    // out of memory even for the placeholder: stop until the page changes
                    return;
                }
                if (g == gen && Math.abs(index - center) <= 1) {
                    cache.put(index, b);
                    kept = true;
                }
                queuePumpLocked();
            }
            if (kept) {
                ui.post(new Runnable() {
                    @Override public void run() { listener.onPageReady(index); }
                });
            }
        }
    };

    /**
     * Renders a page. Fit page: every page gets the same bitmap size (the curl needs one page
     * shape), drawn centred and scaled to fit. Fit width: the page's own height, capped.
     */
    private Bitmap render(int index, int m, int w, int h, float zoom) {
        if (renderer == null || index < 0 || index >= count) return null;
        PdfRenderer.Page page = null;
        long t0 = System.currentTimeMillis();
        try {
            page = renderer.openPage(index);
            int fullW = Math.max(1, page.getWidth()), fullH = Math.max(1, page.getHeight());
            float cl = cropL, ct = cropT, cr = cropR, cb = cropB;
            // the cropped area is "the page" from here on
            int pw = Math.max(1, Math.round(fullW * (cr - cl))), ph = Math.max(1, Math.round(fullH * (cb - ct)));
            int bw, bh;
            float s;
            if (m == FIT_PAGE) {
                int[] size = fitPageSize(w, h);
                bw = size[0];
                bh = size[1];
                s = Math.min(bw / (float) pw, bh / (float) ph);
            } else {
                s = w / (float) pw;
                bw = w;
                bh = Math.min(Math.max(1, Math.round(ph * s)), h * MAX_SCREENS_TALL);
            }
            float z = zoom;
            if ((long) bw * bh * z * z > MAX_ZOOM_PIXELS && z > 1f) {
                z = Math.max(1f, (float) Math.sqrt(MAX_ZOOM_PIXELS / ((double) bw * bh)));
            }
            bw = Math.round(bw * z);
            bh = Math.round(bh * z);
            s *= z;
            // PdfRenderer wants ARGB_8888 and leaves untouched pixels transparent: start white
            Bitmap b = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
            b.eraseColor(Color.WHITE);
            Matrix mx = new Matrix();
            mx.setScale(s, s);
            mx.postTranslate(-cl * fullW * s + (bw - pw * s) / 2f,
                    -ct * fullH * s + (m == FIT_PAGE ? (bh - ph * s) / 2f : 0f));
            page.render(b, null, mx, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
            Log.d(TAG, "page " + (index + 1) + " " + bw + "x" + bh + " in "
                    + (System.currentTimeMillis() - t0) + " ms");
            return b;
        } catch (OutOfMemoryError e) {
            Log.w(TAG, "out of memory rendering page " + (index + 1));
            return null;
        } catch (RuntimeException e) {
            Log.w(TAG, "page " + (index + 1) + " failed", e);
            return null;
        } finally {
            if (page != null) {
                try { page.close(); } catch (RuntimeException ignored) { }
            }
        }
    }

    private Bitmap failedPage(int[] size) {
        try {
            Bitmap b = Bitmap.createBitmap(size[0], size[1], Bitmap.Config.ARGB_8888);
            b.eraseColor(Color.WHITE);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setColor(0xFF666666);
            p.setTextSize(15 * ctx.getResources().getDisplayMetrics().scaledDensity);
            p.setTextAlign(Paint.Align.CENTER);
            new Canvas(b).drawText(ctx.getString(R.string.page_failed), size[0] / 2f, size[1] / 2f, p);
            return b;
        } catch (OutOfMemoryError e) {
            return null;
        }
    }

    private void doOpen(Uri uri) {
        String title = null, path = null, key;
        long size = -1;
        boolean copied = false;
        try {
            if ("file".equals(uri.getScheme())) {
                path = uri.getPath();
            } else if ("content".equals(uri.getScheme())) {
                Cursor c = null;
                try {
                    c = ctx.getContentResolver().query(uri, null, null, null, null);
                    if (c != null && c.moveToFirst()) {
                        int i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                        if (i >= 0) title = c.getString(i);
                        i = c.getColumnIndex("_data");
                        if (i >= 0) path = c.getString(i);
                    }
                } catch (RuntimeException e) {
                    // some providers refuse the query; the name is only cosmetic
                } finally {
                    if (c != null) c.close();
                }
            }
            if (path != null && !new File(path).canRead()) path = null;
            if (path != null) {
                File f = new File(path);
                size = f.length();
                if (title == null) title = f.getName();
                pfd = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
                key = f.getAbsolutePath() + ":" + size;
            } else {
                if ("file".equals(uri.getScheme())) {
                    fail(R.string.err_missing);
                    return;
                }
                pfd = ctx.getContentResolver().openFileDescriptor(uri, "r");
                key = uri.toString();
                if (pfd == null) {
                    fail(R.string.err_missing);
                    return;
                }
                if (!seekable(pfd)) {
                    ParcelFileDescriptor copy = copyToCache(pfd);
                    pfd = null;
                    if (copy == null) {
                        fail(R.string.err_too_big);
                        return;
                    }
                    pfd = copy;
                    copied = true;
                }
            }
        } catch (SecurityException e) {
            // no storage permission for a path, or an expired grant for a content uri
            closeRenderer();
            fail("file".equals(uri.getScheme()) ? R.string.err_storage : R.string.err_missing);
            return;
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "open " + uri, e);
            closeRenderer();
            fail(R.string.err_missing);
            return;
        }
        if (title == null) title = uri.getLastPathSegment();
        if (title == null) title = "PDF";
        if (title.toLowerCase().endsWith(".pdf")) title = title.substring(0, title.length() - 4);

        try {
            renderer = new PdfRenderer(pfd);
        } catch (SecurityException e) {
            closeRenderer();
            fail(R.string.err_password);
            return;
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "PdfRenderer " + uri, e);
            closeRenderer();
            fail(R.string.err_broken);
            return;
        }
        int n = renderer.getPageCount();
        if (n <= 0) {
            closeRenderer();
            fail(R.string.err_empty);
            return;
        }
        int start = Math.max(0, Math.min(n - 1, Store.lastPage(ctx, key)));
        PdfRenderer.Page p = null;
        try {
            p = renderer.openPage(start);
            refW = p.getWidth();
            refH = p.getHeight();
        } catch (RuntimeException e) {
            refW = 0;
            refH = 0;
        } finally {
            if (p != null) p.close();
        }
        detectCrop(n);
        count = n;
        final int fn = n, fs = start;
        final String ft = title, fk = key;
        final String fr = path != null ? Uri.fromFile(new File(path)).toString() : uri.toString();
        final boolean fc = copied;
        ui.post(new Runnable() {
            @Override public void run() { listener.onOpened(fn, fs, ft, fk, fr, fc); }
        });
    }

    private void fail(final int res) {
        ui.post(new Runnable() {
            @Override public void run() { listener.onFailed(res); }
        });
    }

    private void closeRenderer() {
        if (renderer != null) {
            try {
                renderer.close(); // closes pfd as well
            } catch (RuntimeException ignored) { }
            renderer = null;
            pfd = null;
        }
        if (pfd != null) {
            try { pfd.close(); } catch (IOException ignored) { }
            pfd = null;
        }
    }

    private static boolean seekable(ParcelFileDescriptor fd) {
        try {
            Os.lseek(fd.getFileDescriptor(), 0, OsConstants.SEEK_SET);
            return true;
        } catch (ErrnoException e) {
            return false;
        }
    }

    /** Copies a stream to the cache (capped); null if it was too big or the copy failed. */
    private ParcelFileDescriptor copyToCache(ParcelFileDescriptor src) {
        File out = new File(ctx.getCacheDir(), "stream.pdf");
        long total = 0;
        boolean ok = false;
        InputStream in = new ParcelFileDescriptor.AutoCloseInputStream(src);
        OutputStream os = null;
        try {
            os = new FileOutputStream(out);
            byte[] buf = new byte[64 * 1024];
            int r;
            while ((r = in.read(buf)) > 0) {
                total += r;
                if (total > MAX_COPY) return null;
                os.write(buf, 0, r);
            }
            ok = true;
        } catch (IOException e) {
            Log.w(TAG, "copy failed", e);
            return null;
        } finally {
            try { in.close(); } catch (IOException ignored) { }
            if (os != null) {
                try { os.close(); } catch (IOException ignored) { }
            }
            if (!ok) out.delete();
        }
        try {
            return ParcelFileDescriptor.open(out, ParcelFileDescriptor.MODE_READ_ONLY);
        } catch (IOException e) {
            return null;
        } finally {
            out.delete(); // the open descriptor keeps the data until the document is closed
        }
    }
}
