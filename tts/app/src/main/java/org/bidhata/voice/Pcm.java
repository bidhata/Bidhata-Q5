package org.bidhata.voice;

/** Sample conversions. */
final class Pcm {
    private Pcm() { }

    static short[] toShorts(float[] f) {
        short[] s = new short[f.length];
        for (int i = 0; i < f.length; i++) {
            float x = f[i];
            if (x > 1f) x = 1f; else if (x < -1f) x = -1f;
            s[i] = (short) (x * 32767f);
        }
        return s;
    }

    /** Linear resampling; only used when two voices with different rates share one request. */
    static short[] resample(short[] in, int from, int to) {
        if (from == to || in.length == 0) return in;
        int n = (int) ((long) in.length * to / from);
        short[] out = new short[n];
        double step = (double) from / to;
        for (int i = 0; i < n; i++) {
            double p = i * step;
            int k = (int) p;
            double fr = p - k;
            int a = in[Math.min(k, in.length - 1)], b = in[Math.min(k + 1, in.length - 1)];
            out[i] = (short) Math.round(a + (b - a) * fr);
        }
        return out;
    }

    /** Little-endian bytes, as AudioFormat.ENCODING_PCM_16BIT and WAV want them. */
    static void toBytes(short[] s, int off, int len, byte[] out) {
        for (int i = 0; i < len; i++) {
            short v = s[off + i];
            out[2 * i] = (byte) v;
            out[2 * i + 1] = (byte) (v >> 8);
        }
    }

    /** Joins chunks into one array. */
    static final class Builder {
        private final java.util.ArrayList<short[]> parts = new java.util.ArrayList<short[]>();
        private int n;

        void add(short[] s) { parts.add(s); n += s.length; }

        int length() { return n; }

        short[] build() {
            short[] out = new short[n];
            int p = 0;
            for (short[] s : parts) { System.arraycopy(s, 0, out, p, s.length); p += s.length; }
            return out;
        }
    }
}
