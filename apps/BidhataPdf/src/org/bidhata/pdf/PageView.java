package org.bidhata.pdf;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

/**
 * The page without the curl: used when the curl is off, in fit-width mode (the page may be
 * taller than the screen and is panned vertically) and while zoomed in (2x, panned freely).
 */
final class PageView extends View {

    /** How far double-tap enlarges (the reader's Zoom setting). */
    float zoom = 2f;

    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF dst = new RectF();
    private Bitmap page, zoomPage;
    private boolean zoomed;
    private float scrollY;      // fit width: how far down the page we are
    private float zx, zy;       // zoomed: where the page's top-left corner is on screen
    private String message;
    private int bg;

    PageView(Context c) {
        super(c);
        textPaint.setColor(c.getColor(R.color.text_dim));
        textPaint.setTextSize(15 * c.getResources().getDisplayMetrics().scaledDensity);
        textPaint.setTextAlign(Paint.Align.CENTER);
        bg = c.getColor(R.color.reader_bg);
    }

    void setFilter(ColorFilter f) {
        paint.setColorFilter(f);
        invalidate();
    }

    /** A new page; fromEnd shows its bottom first (going back in fit-width mode). */
    void setPage(Bitmap b, boolean fromEnd) {
        if (b != page) {
            page = b;
            scrollY = fromEnd && b != null ? Math.max(0, b.getHeight() - getHeight()) : 0;
        }
        invalidate();
    }

    /** Same page, sharper bitmap (or a re-render after night/fit changes): keep the position. */
    void replacePage(Bitmap b) {
        page = b;
        clampScroll();
        invalidate();
    }

    Bitmap page() {
        return page;
    }

    void setMessage(String m) {
        message = m;
        invalidate();
    }

    boolean isZoomed() {
        return zoomed;
    }

    /** Zoom in so that the point under the finger stays where it is. */
    void zoomAt(float x, float y) {
        if (page == null) return;
        float left = baseLeft(), top = baseTop();
        zoomed = true;
        zx = x - (x - left) * zoom;
        zy = y - (y - top) * zoom;
        clampZoom();
        invalidate();
    }

    void setZoomPage(Bitmap b) {
        zoomPage = b;
        invalidate();
    }

    void unzoom() {
        zoomed = false;
        zoomPage = null;
        invalidate();
    }

    /** Drags the page; returns true if anything moved. */
    boolean panBy(float dx, float dy) {
        if (page == null) return false;
        if (zoomed) {
            float ox = zx, oy = zy;
            zx += dx;
            zy += dy;
            clampZoom();
            invalidate();
            return ox != zx || oy != zy;
        }
        float old = scrollY;
        scrollY -= dy;
        clampScroll();
        invalidate();
        return old != scrollY;
    }

    /** True if the page is taller than the screen (fit width), so vertical drags pan it. */
    boolean canScroll() {
        return page != null && page.getHeight() > getHeight();
    }

    private float baseLeft() {
        return (getWidth() - page.getWidth()) / 2f;
    }

    private float baseTop() {
        int h = page.getHeight();
        return h <= getHeight() ? (getHeight() - h) / 2f : -scrollY;
    }

    private void clampScroll() {
        if (page == null) return;
        scrollY = Math.max(0, Math.min(scrollY, page.getHeight() - getHeight()));
    }

    private void clampZoom() {
        float cw = page.getWidth() * zoom, ch = page.getHeight() * zoom;
        zx = cw <= getWidth() ? (getWidth() - cw) / 2f : Math.max(getWidth() - cw, Math.min(0, zx));
        zy = ch <= getHeight() ? (getHeight() - ch) / 2f : Math.max(getHeight() - ch, Math.min(0, zy));
    }

    @Override
    protected void onDraw(Canvas c) {
        c.drawColor(bg);
        if (page == null) {
            if (message != null) c.drawText(message, getWidth() / 2f, getHeight() / 2f, textPaint);
            return;
        }
        if (zoomed) {
            dst.set(zx, zy, zx + page.getWidth() * zoom, zy + page.getHeight() * zoom);
            // until the sharp 2x render arrives, the screen-sized page is stretched
            c.drawBitmap(zoomPage != null ? zoomPage : page, null, dst, paint);
        } else {
            c.drawBitmap(page, baseLeft(), baseTop(), paint);
        }
    }
}
