package org.bidhata.player;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Process;
import android.util.AttributeSet;
import android.view.View;

/**
 * Spectrum bars over the bottom of the cover. The engine's tap is switched on only while this
 * runs; bars are read on a small background thread (~30 a second) and drawn with paints and
 * arrays made once. Styles: bars, mirrored bars, wave.
 */
public class VisualizerView extends View {

    static final String PREF_ON = "np.visualizer", PREF_STYLE = "np.visualizer_style";
    static final int BARS = 0, MIRROR = 1, WAVE = 2;

    private static final int MAX_BARS = 64;
    private static final long FRAME_MS = 33;

    private final float[] level = new float[MAX_BARS];
    private volatile int count = 48;
    private int style;

    private final Paint bar = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint scrim = new Paint();
    private final Path wave = new Path();
    private final Path waveFill = new Path();

    private HandlerThread thread;
    private volatile Handler worker;
    /** true while the engine tap is on and bars are being read */
    private boolean running;

    public VisualizerView(Context c, AttributeSet a) {
        super(c, a);
        float dp = getResources().getDisplayMetrics().density;
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(2 * dp);
        line.setStrokeJoin(Paint.Join.ROUND);
        line.setStrokeCap(Paint.Cap.ROUND);
        setColor(CoverColors.AMBER);
    }

    void setColor(int c) {
        bar.setColor(c);
        line.setColor(c);
        fill.setColor(c);
        fill.setAlpha(70);
        invalidate();
    }

    /** The dark fade behind the bars: wanted over a square cover, not around a round record. */
    void setScrim(boolean on) {
        if (on == scrimOn) return;
        scrimOn = on;
        invalidate();
    }

    private boolean scrimOn = true;

    void setStyle(int s) {
        style = s;
        invalidate();
    }

    /**
     * On: switch the engine's tap on and read bars. Off: switch it off at once and let the
     * bars fall back down without touching the engine.
     */
    void setRunning(boolean on) {
        if (on == running) return;
        running = on;
        if (worker == null) {
            if (!on) return;
            thread = new HandlerThread("visualizer", Process.THREAD_PRIORITY_DISPLAY);
            thread.start();
            worker = new Handler(thread.getLooper());
        }
        worker.removeCallbacks(poll);
        worker.removeCallbacks(fall);
        // the same thread does on and off, so an off can never overtake an on
        if (on) {
            worker.post(new Runnable() {
                @Override public void run() { safeActive(true); }
            });
            worker.post(poll);
        } else {
            worker.post(new Runnable() {
                @Override public void run() { safeActive(false); }
            });
            worker.post(fall);
        }
    }

    private static void safeActive(boolean on) {
        try { Engine.visualizerActive(on); } catch (Throwable ignored) { }
    }

    private final Runnable poll = new Runnable() {
        @Override public void run() {
            float[] got = null;
            try { got = Engine.visualizerBars(); } catch (Throwable ignored) { }
            int n = got != null ? Math.min(got.length, MAX_BARS) : 0;
            if (n > 0) {
                count = n;
                for (int i = 0; i < n; i++) {
                    float v = Math.max(0f, Math.min(1f, got[i]));
                    // quick to rise, slower to fall: calmer to look at
                    level[i] = v > level[i] ? v : level[i] * 0.82f + v * 0.18f;
                }
            } else {
                decay();
            }
            postInvalidateOnAnimation();
            Handler hd = worker;
            if (hd != null) hd.postDelayed(this, FRAME_MS);
        }
    };

    private final Runnable fall = new Runnable() {
        @Override public void run() {
            boolean moving = decay();
            postInvalidateOnAnimation();
            Handler hd = worker;
            if (moving && hd != null) hd.postDelayed(this, FRAME_MS);
        }
    };

    /** One step down; false once everything is flat. */
    private boolean decay() {
        boolean any = false;
        for (int i = 0; i < count; i++) {
            level[i] *= 0.8f;
            if (level[i] < 0.004f) level[i] = 0;
            else any = true;
        }
        return any;
    }

    @Override
    protected void onDetachedFromWindow() {
        setRunning(false);
        if (thread != null) {
            thread.quitSafely(); // runs the pending "off" first
            thread = null;
            worker = null;
        }
        super.onDetachedFromWindow();
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        scrim.setShader(new LinearGradient(0, 0, 0, h, 0x00000000, 0xA0000000, Shader.TileMode.CLAMP));
    }

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight();
        if (scrimOn) c.drawRect(0, 0, w, h, scrim);
        int n = count;
        float pad = h * 0.12f, avail = h - pad;
        float slot = (float) w / n, gap = slot * 0.3f;
        switch (style) {
            case MIRROR: {
                float mid = h / 2f + pad / 4f, half = (avail - pad / 2f) / 2f;
                for (int i = 0; i < n; i++) {
                    float v = Math.max(0.02f, level[i]) * half;
                    float x = i * slot + gap / 2f;
                    c.drawRect(x, mid - v, x + slot - gap, mid + v, bar);
                }
                break;
            }
            case WAVE: {
                float base = h - pad / 2f;
                wave.rewind();
                waveFill.rewind();
                float px = 0, py = base - level[0] * avail;
                wave.moveTo(px, py);
                waveFill.moveTo(0, base);
                waveFill.lineTo(px, py);
                for (int i = 1; i < n; i++) {
                    float x = (i + 0.5f) * slot, y = base - level[i] * avail;
                    float mx = (px + x) / 2f, my = (py + y) / 2f;
                    wave.quadTo(px, py, mx, my);
                    waveFill.quadTo(px, py, mx, my);
                    px = x;
                    py = y;
                }
                wave.lineTo(w, py);
                waveFill.lineTo(w, py);
                waveFill.lineTo(w, base);
                waveFill.close();
                c.drawPath(waveFill, fill);
                c.drawPath(wave, line);
                break;
            }
            default: {
                float base = h - pad / 2f;
                for (int i = 0; i < n; i++) {
                    float v = Math.max(0.015f, level[i]) * avail;
                    float x = i * slot + gap / 2f;
                    c.drawRect(x, base - v, x + slot - gap, base, bar);
                }
            }
        }
    }
}
