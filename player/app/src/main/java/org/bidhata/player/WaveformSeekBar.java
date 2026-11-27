package org.bidhata.player;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.widget.SeekBar;

/**
 * The Now playing seek bar. A plain SeekBar until the song's waveform is known; then the same
 * control (touch, keys, accessibility) drawn as the song's loudness outline, played part in
 * the accent colour.
 */
public class WaveformSeekBar extends SeekBar {

    /** unplayed part: faint white, so it reads on every backdrop (surface_hi can be darker than it) */
    static final int UNPLAYED = 0x38FFFFFF;

    private float[] peaks;
    private final Paint played = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rest = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint head = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float dp;

    public WaveformSeekBar(Context c, AttributeSet a) {
        super(c, a);
        dp = getResources().getDisplayMetrics().density;
        rest.setColor(UNPLAYED);
        head.setColor(c.getColor(R.color.text));
        played.setColor(CoverColors.AMBER);
    }

    /** Peaks 0..1 (any count), or null for the ordinary bar. */
    void setPeaks(float[] p) {
        peaks = p;
        invalidate();
    }

    boolean hasPeaks() { return peaks != null; }

    void setAccent(int c) {
        played.setColor(c);
        invalidate();
    }

    @Override
    protected synchronized void onDraw(Canvas c) {
        float[] p = peaks;
        if (p == null || p.length == 0) {
            super.onDraw(c);
            return;
        }
        int w = getWidth() - getPaddingLeft() - getPaddingRight();
        float left = getPaddingLeft(), mid = getHeight() / 2f, half = getHeight() * 0.42f;
        // one bar per ~3 dp; several peaks share a bar when the bar is narrow
        int bars = Math.max(1, Math.min(p.length, (int) (w / (3 * dp))));
        float slot = (float) w / bars, bw = Math.max(1f, slot * 0.62f);
        float at = getMax() > 0 ? (float) getProgress() / getMax() : 0f;
        for (int i = 0; i < bars; i++) {
            int a = i * p.length / bars, b = Math.max(a + 1, (i + 1) * p.length / bars);
            float v = 0;
            for (int k = a; k < b; k++) v = Math.max(v, p[k]);
            float hgt = Math.max(dp, v * half);
            float x = left + i * slot + (slot - bw) / 2f;
            c.drawRect(x, mid - hgt, x + bw, mid + hgt, (i + 0.5f) / bars <= at ? played : rest);
        }
        float hx = left + at * w;
        c.drawRect(hx - dp, mid - half, hx + dp, mid + half, head);
    }
}
