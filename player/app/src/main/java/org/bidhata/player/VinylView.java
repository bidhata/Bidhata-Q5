package org.bidhata.player;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.SweepGradient;
import android.os.SystemClock;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.view.View;

/**
 * A record in place of a missing cover. The disc and its label are drawn once into bitmaps
 * at display size; each frame only rotates them. The light reflection stays still on top,
 * as it would on a real turntable. Spins up and slows down gently, and only while asked to.
 */
public class VinylView extends View {

    /** one turn every 5 s: calm, but you can see it is turning */
    private static final float DEG_PER_MS = 360f / 5000f;
    /** about 30 frames a second is plenty for a slow turn and half the work of 60 */
    private static final long FRAME_MS = 33;
    /** spin-up / spin-down time constant */
    private static final float EASE_MS = 300f;

    private Bitmap disc, label, sheen;
    private final Paint bmp = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private String title = "", artist = "";
    private int labelColor = CoverColors.AMBER;

    private float angle, speed;      // speed 0..1 of full speed
    private boolean spin;
    private long last;
    private boolean ticking;

    public VinylView(Context c, AttributeSet a) { super(c, a); }

    /** The largest square that fits, like the cover. */
    @Override
    protected void onMeasure(int w, int h) {
        super.onMeasure(w, h);
        int side = Math.min(getMeasuredWidth(), getMeasuredHeight());
        setMeasuredDimension(side, side);
    }

    void setLabel(String title, String artist, int color) {
        if (title.equals(this.title) && artist.equals(this.artist) && color == labelColor && label != null) return;
        this.title = title;
        this.artist = artist;
        this.labelColor = color;
        renderLabel();
        invalidate();
    }

    /** Turn when true (playing and on screen); coasts to a stop when false. */
    void setSpinning(boolean on) {
        if (on == spin) return;
        spin = on;
        if (!ticking && (on || speed > 0)) {
            ticking = true;
            last = SystemClock.uptimeMillis();
            removeCallbacks(frame);
            postOnAnimation(frame);
        }
    }

    /** Stop at once, no coasting (screen going away). */
    void halt() {
        spin = false;
        speed = 0;
        ticking = false;
        removeCallbacks(frame);
    }

    private final Runnable frame = new Runnable() {
        @Override public void run() {
            long now = SystemClock.uptimeMillis();
            float dt = Math.min(100, now - last);
            last = now;
            float target = spin ? 1f : 0f;
            speed += (target - speed) * Math.min(1f, dt / EASE_MS);
            if (!spin && speed < 0.01f) speed = 0;
            angle = (angle + speed * DEG_PER_MS * dt) % 360f;
            invalidate();
            if (speed > 0 || spin) postDelayed(this, FRAME_MS);
            else ticking = false;
        }
    };

    @Override
    protected void onDetachedFromWindow() {
        halt();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        int side = Math.min(w, h);
        if (side <= 0) return;
        if (disc == null || disc.getWidth() != side) {
            disc = renderDisc(side);
            sheen = renderSheen(side);
            renderLabel();
        }
    }

    @Override
    protected void onDraw(Canvas c) {
        if (disc == null) return;
        float cx = getWidth() / 2f, cy = getHeight() / 2f;
        float left = cx - disc.getWidth() / 2f, top = cy - disc.getHeight() / 2f;
        c.save();
        c.rotate(angle, cx, cy);
        c.drawBitmap(disc, left, top, bmp);
        if (label != null) c.drawBitmap(label, cx - label.getWidth() / 2f, cy - label.getHeight() / 2f, bmp);
        c.restore();
        c.drawBitmap(sheen, left, top, bmp);
    }

    // ---- drawn once ----

    private Bitmap renderDisc(int side) {
        Bitmap b = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        float r = side / 2f, cx = r, cy = r;
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        // the black disc, a touch lighter toward the rim
        p.setShader(new RadialGradient(cx, cy, r, new int[] { 0xFF0B0B0C, 0xFF141416, 0xFF1A1A1C },
                new float[] { 0f, 0.85f, 1f }, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, r - 1, p);
        p.setShader(null);

        // grooves: fine rings, with a few wider gaps between "tracks" so the turn is visible
        p.setStyle(Paint.Style.STROKE);
        float inner = r * 0.36f, outer = r * 0.95f;
        float step = Math.max(1.5f, side / 200f);
        java.util.Random rnd = new java.util.Random(7);
        for (float gr = inner; gr < outer; gr += step) {
            int a = 18 + rnd.nextInt(14);
            p.setColor(Color.argb(a, 255, 255, 255));
            p.setStrokeWidth(0.6f);
            c.drawCircle(cx, cy, gr, p);
        }
        p.setColor(0xFF060607);
        p.setStrokeWidth(step * 1.6f);
        for (float f : new float[] { 0.52f, 0.66f, 0.79f, 0.89f }) c.drawCircle(cx, cy, r * f, p);

        // a slightly brighter arc: something for the eye to follow as it turns
        p.setStrokeWidth(r * 0.30f);
        p.setShader(new SweepGradient(cx, cy, new int[] { 0x00FFFFFF, 0x10FFFFFF, 0x00FFFFFF, 0x00FFFFFF },
                new float[] { 0f, 0.06f, 0.12f, 1f }));
        c.drawCircle(cx, cy, r * 0.70f, p);
        p.setShader(null);

        // rim
        p.setStrokeWidth(Math.max(1f, side / 240f));
        p.setColor(0x33FFFFFF);
        c.drawCircle(cx, cy, r - 1.5f, p);
        return b;
    }

    /** The light sitting on the vinyl: two soft opposite wedges, not turning. */
    private Bitmap renderSheen(int side) {
        Bitmap b = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        float r = side / 2f;
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(r * 0.58f);
        int hi = 0x24FFFFFF, no = 0x00FFFFFF;
        p.setShader(new SweepGradient(r, r,
                new int[] { no, hi, no, no, hi, no, no },
                new float[] { 0.04f, 0.12f, 0.22f, 0.54f, 0.62f, 0.72f, 1f }));
        c.drawCircle(r, r, r * 0.66f, p);
        return b;
    }

    private void renderLabel() {
        if (disc == null) return;
        int side = disc.getWidth();
        int d = Math.round(side * 0.34f);
        if (label == null || label.getWidth() != d) label = Bitmap.createBitmap(d, d, Bitmap.Config.ARGB_8888);
        else label.eraseColor(Color.TRANSPARENT);
        Canvas c = new Canvas(label);
        float r = d / 2f;
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        int deep = CoverColors.mix(labelColor, 0xFF000000, 0.35f);
        p.setShader(new RadialGradient(r, r * 0.8f, r, labelColor, deep, Shader.TileMode.CLAMP));
        c.drawCircle(r, r, r, p);
        p.setShader(null);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1f, d / 90f));
        p.setColor(0x33000000);
        c.drawCircle(r, r, r * 0.92f, p);
        p.setStyle(Paint.Style.FILL);

        // dark text on a light label, light text on a dark one
        boolean light = CoverColors.luminance(labelColor) > 0.3;
        int ink = light ? 0xE6141414 : 0xF2F4F4F4;
        TextPaint tp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        tp.setColor(ink);
        tp.setTypeface(android.graphics.Typeface.SERIF);
        tp.setTextSize(Math.max(9f, d * 0.105f));
        int width = Math.round(d * 0.72f);
        StaticLayout tl = StaticLayout.Builder.obtain(title, 0, title.length(), tp, width)
                .setAlignment(Layout.Alignment.ALIGN_CENTER)
                .setMaxLines(2).setEllipsize(TextUtils.TruncateAt.END).build();
        c.save();
        c.translate((d - width) / 2f, r * 0.62f - tl.getHeight());
        tl.draw(c);
        c.restore();
        if (!artist.isEmpty()) {
            TextPaint ap = new TextPaint(tp);
            ap.setTypeface(android.graphics.Typeface.DEFAULT);
            ap.setTextSize(tp.getTextSize() * 0.72f);
            ap.setAlpha(170);
            StaticLayout al = StaticLayout.Builder.obtain(artist, 0, artist.length(), ap, width)
                    .setAlignment(Layout.Alignment.ALIGN_CENTER)
                    .setMaxLines(1).setEllipsize(TextUtils.TruncateAt.END).build();
            c.save();
            c.translate((d - width) / 2f, r * 1.32f);
            al.draw(c);
            c.restore();
        }

        // spindle hole
        p.setColor(0xFF0B0B0C);
        c.drawCircle(r, r, Math.max(2f, d * 0.045f), p);
        p.setColor(0x40FFFFFF);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1f);
        c.drawCircle(r, r, Math.max(2f, d * 0.045f), p);
    }
}
