package org.bidhata.player;

/** One filter of the equalizer. Plain Java so the parsers can be tested off the device. */
final class SoundBand {
    // the engine's numbering (Engine.setEqualizer)
    static final int PEAKING = 0, LOW_SHELF = 1, HIGH_SHELF = 2, LOW_PASS = 3, HIGH_PASS = 4, BAND_PASS = 5, NOTCH = 6;
    static final String[] JSON_NAMES = { "peaking", "lowShelf", "highShelf", "lowPass", "highPass", "bandPass", "notch" };
    static final String[] SHORT = { "PK", "LS", "HS", "LP", "HP", "BP", "NO" };

    static final float MIN_FREQ = 20f, MAX_FREQ = 20000f;
    static final float MAX_GAIN = 20f;
    static final float MIN_Q = 0.1f, MAX_Q = 20f;

    int type;
    float freq, gain, q;
    boolean on = true;

    SoundBand(int type, float freq, float gain, float q) {
        this.type = type;
        this.freq = freq;
        this.gain = gain;
        this.q = q;
        clamp();
    }

    SoundBand copy() {
        SoundBand b = new SoundBand(type, freq, gain, q);
        b.on = on;
        return b;
    }

    void clamp() {
        if (type < PEAKING || type > NOTCH) type = PEAKING;
        if (!(freq >= MIN_FREQ)) freq = freq > MIN_FREQ ? freq : MIN_FREQ; // also catches NaN
        if (freq > MAX_FREQ) freq = MAX_FREQ;
        if (!(Math.abs(gain) <= MAX_GAIN)) gain = Float.isNaN(gain) ? 0f : Math.signum(gain) * MAX_GAIN;
        if (!(q >= MIN_Q)) q = MIN_Q;
        if (q > MAX_Q) q = MAX_Q;
    }

    /** Filters that ignore gain (pass/notch) */
    boolean hasGain() { return type <= HIGH_SHELF; }

    static int typeFromJson(String s) {
        for (int i = 0; i < JSON_NAMES.length; i++) if (JSON_NAMES[i].equalsIgnoreCase(s)) return i;
        return PEAKING;
    }

    /**
     * This filter's gain (dB) at frequency f, from the same RBJ cookbook biquads the engine runs
     * (rust/src/audio/equalizer.rs), so the curve on screen is what you hear.
     */
    double responseDb(double f, double fs) {
        double nyq = fs * 0.5;
        double f0 = Math.min(Math.max(freq, 1.0), nyq * 0.99);
        double w0 = 2 * Math.PI * f0 / fs;
        double cw = Math.cos(w0), alpha = Math.sin(w0) / (2 * q);
        double a = Math.pow(10, gain / 40.0), sq = Math.sqrt(a);
        double b0, b1, b2, a0, a1, a2;
        switch (type) {
            case LOW_SHELF:
                b0 = a * ((a + 1) - (a - 1) * cw + 2 * sq * alpha);
                b1 = 2 * a * ((a - 1) - (a + 1) * cw);
                b2 = a * ((a + 1) - (a - 1) * cw - 2 * sq * alpha);
                a0 = (a + 1) + (a - 1) * cw + 2 * sq * alpha;
                a1 = -2 * ((a - 1) + (a + 1) * cw);
                a2 = (a + 1) + (a - 1) * cw - 2 * sq * alpha;
                break;
            case HIGH_SHELF:
                b0 = a * ((a + 1) + (a - 1) * cw + 2 * sq * alpha);
                b1 = -2 * a * ((a - 1) + (a + 1) * cw);
                b2 = a * ((a + 1) + (a - 1) * cw - 2 * sq * alpha);
                a0 = (a + 1) - (a - 1) * cw + 2 * sq * alpha;
                a1 = 2 * ((a - 1) - (a + 1) * cw);
                a2 = (a + 1) - (a - 1) * cw - 2 * sq * alpha;
                break;
            case LOW_PASS:
                b0 = (1 - cw) / 2; b1 = 1 - cw; b2 = b0; a0 = 1 + alpha; a1 = -2 * cw; a2 = 1 - alpha;
                break;
            case HIGH_PASS:
                b0 = (1 + cw) / 2; b1 = -(1 + cw); b2 = b0; a0 = 1 + alpha; a1 = -2 * cw; a2 = 1 - alpha;
                break;
            case BAND_PASS:
                b0 = alpha; b1 = 0; b2 = -alpha; a0 = 1 + alpha; a1 = -2 * cw; a2 = 1 - alpha;
                break;
            case NOTCH:
                b0 = 1; b1 = -2 * cw; b2 = 1; a0 = 1 + alpha; a1 = -2 * cw; a2 = 1 - alpha;
                break;
            default:
                b0 = 1 + alpha * a; b1 = -2 * cw; b2 = 1 - alpha * a;
                a0 = 1 + alpha / a; a1 = -2 * cw; a2 = 1 - alpha / a;
        }
        // |H(e^jw)| with z^-1 = cos w - j sin w
        double w = 2 * Math.PI * Math.min(f, nyq) / fs;
        double c1 = Math.cos(w), s1 = Math.sin(w), c2 = Math.cos(2 * w), s2 = Math.sin(2 * w);
        double nr = b0 + b1 * c1 + b2 * c2, ni = -(b1 * s1 + b2 * s2);
        double dr = a0 + a1 * c1 + a2 * c2, di = -(a1 * s1 + a2 * s2);
        double mag2 = (nr * nr + ni * ni) / Math.max(dr * dr + di * di, 1e-30);
        return 10 * Math.log10(Math.max(mag2, 1e-12));
    }
}
