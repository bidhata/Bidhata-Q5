package org.bidhata.player;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewParent;

import java.util.List;

/**
 * The equalizer drawn as its real frequency response. In graphic mode it is also the control:
 * ten columns, drag a band up or down (relative to where the finger lands, so a tap never
 * jumps a band) and double-tap to put it back to 0 dB. In parametric mode it shows the curve
 * with a dot per filter.
 *
 * The curve is computed when the bands change, never while drawing; onDraw allocates nothing.
 */
public class SoundEqView extends View {

    interface Listener {
        void onBandChanged(int band, float db);
        /** the finger left the view: a good time to save */
        void onBandsCommitted();
    }

    private static final int POINTS = 72;
    private static final double FS = 48000;

    private final float density;
    private final Paint grid = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint zero = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint curve = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint trackOn = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumb = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumbHole = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint label = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint valuePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path curvePath = new Path();
    private final Path fillPath = new Path();

    private final double[] freqs = new double[POINTS];
    // parametric axis marks and scale labels, worked out outside onDraw
    private final float[] markX = new float[3];
    private static final String[] MARKS = { "100", "1k", "10k" };
    private String plusLabel = "+12", minusLabel = "-12";
    private final float[] db = new float[POINTS];
    private final float[] gains = new float[10];
    private final String[] valueText = new String[10];
    private List<SoundBand> bands;
    private boolean graphic = true;
    private boolean dim;
    private float range = 12f;
    private final int accent, dimColor;

    private Listener listener;
    private int active = -1;
    private float downY, downGain;
    private int lastUpBand = -1;
    private long lastUpTime;

    // plot area
    private float left, right, top, bottom;

    public SoundEqView(Context c, AttributeSet a) {
        super(c, a);
        density = c.getResources().getDisplayMetrics().density;
        accent = c.getColor(R.color.accent);
        int text = c.getColor(R.color.text);
        int dimText = c.getColor(R.color.text_dim);
        dimColor = dimText;
        grid.setColor(0x14FFFFFF);
        grid.setStrokeWidth(1);
        zero.setColor(0x33FFFFFF);
        zero.setStrokeWidth(1);
        curve.setColor(accent);
        curve.setStyle(Paint.Style.STROKE);
        curve.setStrokeWidth(2 * density);
        curve.setStrokeJoin(Paint.Join.ROUND);
        fill.setStyle(Paint.Style.FILL);
        track.setColor(c.getColor(R.color.surface_hi));
        track.setStrokeWidth(4 * density);
        track.setStrokeCap(Paint.Cap.ROUND);
        trackOn.setColor(accent);
        trackOn.setAlpha(0x99);
        trackOn.setStrokeWidth(4 * density);
        trackOn.setStrokeCap(Paint.Cap.ROUND);
        thumb.setColor(accent);
        thumbHole.setColor(c.getColor(R.color.bg));
        label.setColor(dimText);
        label.setTextSize(10 * c.getResources().getDisplayMetrics().scaledDensity);
        label.setTextAlign(Paint.Align.CENTER);
        valuePaint.setColor(text);
        valuePaint.setTextSize(11 * c.getResources().getDisplayMetrics().scaledDensity);
        valuePaint.setTextAlign(Paint.Align.CENTER);
        valuePaint.setFakeBoldText(true);
        setFocusable(true);
    }

    void setListener(Listener l) { listener = l; }

    /** Graphic mode: the ten gains are the controls. */
    void showGraphic(float[] g) {
        graphic = true;
        System.arraycopy(g, 0, gains, 0, 10);
        for (int i = 0; i < 10; i++) valueText[i] = SoundUi.db(gains[i]);
        bands = null;
        range = SoundEq.GRAPHIC_MAX;
        geometry();
        layoutFreqs();
        recompute();
    }

    /** Parametric mode: just the curve and a dot per filter. */
    void showBands(List<SoundBand> list) {
        graphic = false;
        bands = list;
        active = -1;
        geometry();
        layoutFreqs();
        recompute();
    }

    /** Drawn faded while the EQ is off. */
    void setDim(boolean d) {
        if (dim == d) return;
        dim = d;
        setAlpha(d ? 0.45f : 1f);
    }

    // ---- geometry ----

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        geometry();
        fill.setShader(new LinearGradient(0, top, 0, bottom, (accent & 0x00FFFFFF) | 0x55000000,
                accent & 0x00FFFFFF, Shader.TileMode.CLAMP));
        layoutFreqs();
        recompute();
    }

    /** The parametric plot leaves room on the left for its dB scale. */
    private void geometry() {
        left = graphic ? 4 * density : 26 * density;
        right = getWidth() - 4 * density;
        top = 22 * density;
        bottom = getHeight() - 18 * density;
    }

    private float colWidth() { return (right - left) / 10f; }

    private float colX(int i) { return left + (i + 0.5f) * colWidth(); }

    /** x of a frequency: graphic columns are (nearly) octaves, so both modes use a log axis. */
    private float freqX(double f) {
        if (graphic) {
            double pos = 0.5 + Math.log(f / 32.0) / Math.log(500.0) * 9.0;
            return (float) (left + pos * colWidth());
        }
        return (float) (left + Math.log(f / 20.0) / Math.log(1000.0) * (right - left));
    }

    private void layoutFreqs() {
        if (right <= left) return;
        for (int i = 0; i < POINTS; i++) {
            double x = i / (double) (POINTS - 1);
            if (graphic) {
                double pos = x * 10.0; // in columns
                freqs[i] = 32.0 * Math.pow(500.0, (pos - 0.5) / 9.0);
            } else {
                freqs[i] = 20.0 * Math.pow(1000.0, x);
            }
        }
    }

    private float dbY(float v) {
        float c = Math.max(-range, Math.min(range, v));
        return top + (bottom - top) * (0.5f - c / (2 * range));
    }

    // ---- the curve ----

    private void recompute() {
        if (right <= left) { invalidate(); return; }
        float max = 0;
        for (int i = 0; i < POINTS; i++) {
            double f = freqs[i], sum = 0;
            if (graphic) {
                for (int k = 0; k < 10; k++) {
                    if (gains[k] == 0f) continue;
                    sum += peaking(k).responseDb(f, FS);
                }
            } else if (bands != null) {
                for (SoundBand b : bands) if (b.on) sum += b.responseDb(f, FS);
            }
            db[i] = (float) sum;
            max = Math.max(max, Math.abs(db[i]));
        }
        if (!graphic) {
            for (SoundBand b : bands) if (b.on && b.hasGain()) max = Math.max(max, Math.abs(b.gain));
            range = Math.min(24f, Math.max(12f, (float) Math.ceil(max / 6f) * 6f));
            int r = Math.round(range);
            plusLabel = "+" + r;
            minusLabel = "-" + r;
            markX[0] = freqX(100);
            markX[1] = freqX(1000);
            markX[2] = freqX(10000);
        }
        curvePath.reset();
        fillPath.reset();
        float w = right - left;
        for (int i = 0; i < POINTS; i++) {
            float x = left + w * i / (POINTS - 1);
            float y = dbY(db[i]);
            if (i == 0) { curvePath.moveTo(x, y); fillPath.moveTo(x, dbY(0)); }
            else curvePath.lineTo(x, y);
            fillPath.lineTo(x, y);
        }
        fillPath.lineTo(right, dbY(0));
        fillPath.close();
        invalidate();
    }

    private final SoundBand scratch = new SoundBand(SoundBand.PEAKING, 1000, 0, SoundEq.GRAPHIC_Q);

    private SoundBand peaking(int k) {
        scratch.freq = SoundEq.FREQS[k];
        scratch.gain = gains[k];
        return scratch;
    }

    @Override
    protected void onDraw(Canvas c) {
        if (right <= left) return;
        // grid: 0 dB, half range, full range
        float yz = dbY(0);
        c.drawLine(left, dbY(range / 2), right, dbY(range / 2), grid);
        c.drawLine(left, dbY(-range / 2), right, dbY(-range / 2), grid);
        c.drawLine(left, top, right, top, grid);
        c.drawLine(left, bottom, right, bottom, grid);
        c.drawLine(left, yz, right, yz, zero);

        float labelY = getHeight() - 5 * density;
        if (graphic) {
            for (int i = 0; i < 10; i++) {
                float x = colX(i);
                c.drawLine(x, top, x, bottom, track);
                float y = dbY(gains[i]);
                if (gains[i] != 0f) c.drawLine(x, yz, x, y, trackOn);
                label.setColor(i == active ? accent : dimColor);
                c.drawText(SoundEq.FREQ_LABELS[i], x, labelY, label);
            }
        } else {
            label.setColor(dimColor);
            for (int i = 0; i < 3; i++) {
                c.drawText(MARKS[i], markX[i], labelY, label);
                c.drawLine(markX[i], top, markX[i], bottom, grid);
            }
            label.setTextAlign(Paint.Align.LEFT);
            c.drawText(plusLabel, 2 * density, top + label.getTextSize() / 2, label);
            c.drawText("0", 2 * density, yz + label.getTextSize() / 3, label);
            c.drawText(minusLabel, 2 * density, bottom, label);
            label.setTextAlign(Paint.Align.CENTER);
        }

        c.drawPath(fillPath, fill);
        c.drawPath(curvePath, curve);

        if (graphic) {
            for (int i = 0; i < 10; i++) {
                float x = colX(i), y = dbY(gains[i]);
                float r = (i == active ? 9 : 7) * density;
                c.drawCircle(x, y, r, thumb);
                c.drawCircle(x, y, r * 0.42f, thumbHole);
            }
            if (active >= 0) {
                float x = Math.max(left + 20 * density, Math.min(right - 20 * density, colX(active)));
                c.drawText(valueText[active], x, top - 8 * density, valuePaint);
            }
        } else if (bands != null) {
            for (SoundBand b : bands) {
                if (!b.on) continue;
                float x = freqX(b.freq);
                float y = b.hasGain() ? dbY(b.gain) : yz;
                c.drawCircle(x, y, 4 * density, thumb);
            }
        }
    }

    // ---- touch (graphic mode only) ----

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (!graphic || !isEnabled()) return false;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                int i = (int) ((e.getX() - left) / colWidth());
                if (i < 0 || i > 9) return false;
                active = i;
                downY = e.getY();
                downGain = gains[i];
                ViewParent p = getParent();
                if (p != null) p.requestDisallowInterceptTouchEvent(true);
                invalidate();
                return true;
            }
            case MotionEvent.ACTION_MOVE: {
                if (active < 0) return false;
                float perDb = (bottom - top) / (2 * range);
                float g = downGain + (downY - e.getY()) / perDb;
                set(active, Math.round(g * 2f) / 2f);
                return true;
            }
            case MotionEvent.ACTION_UP: {
                if (active < 0) return false;
                long now = e.getEventTime();
                boolean tap = Math.abs(e.getY() - downY) < 8 * density;
                if (tap && active == lastUpBand && now - lastUpTime < 350) {
                    set(active, 0f);
                    lastUpBand = -1;
                } else {
                    lastUpBand = tap ? active : -1;
                    lastUpTime = now;
                }
                active = -1;
                invalidate();
                if (listener != null) listener.onBandsCommitted();
                return true;
            }
            case MotionEvent.ACTION_CANCEL:
                active = -1;
                invalidate();
                if (listener != null) listener.onBandsCommitted();
                return true;
            default:
                return true;
        }
    }

    private void set(int i, float g) {
        g = Math.max(-SoundEq.GRAPHIC_MAX, Math.min(SoundEq.GRAPHIC_MAX, g));
        if (g == gains[i]) return;
        gains[i] = g;
        valueText[i] = SoundUi.db(g);
        recompute();
        if (listener != null) listener.onBandChanged(i, g);
    }
}
