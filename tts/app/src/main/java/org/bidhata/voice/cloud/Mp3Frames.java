package org.bidhata.voice.cloud;

/**
 * Cuts an MP3 byte stream, arriving in arbitrary pieces, into whole frames, so each can go to the
 * decoder as one input buffer (what Android's MP3 decoder expects) as soon as it is complete.
 * Layer III only, MPEG-1/2/2.5; bytes that are not a frame header are skipped.
 */
public final class Mp3Frames {
    /** Gets each complete frame. */
    public interface Sink { void frame(byte[] b, int off, int len, int sampleRate, int samples) throws java.io.IOException; }

    private static final int[] BR1 = {0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 0};
    private static final int[] BR2 = {0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160, 0};
    private static final int[] SR1 = {44100, 48000, 32000, 0};

    private byte[] buf = new byte[8192];
    private int len;
    private long frames;

    /** Frames handed out so far. */
    public long frames() { return frames; }

    public void feed(byte[] b, int off, int n, Sink sink) throws java.io.IOException {
        if (len + n > buf.length) {
            byte[] nb = new byte[Math.max(buf.length * 2, len + n)];
            System.arraycopy(buf, 0, nb, 0, len);
            buf = nb;
        }
        System.arraycopy(b, off, buf, len, n);
        len += n;
        int p = 0;
        while (len - p >= 4) {
            int size = frameSize(buf, p);
            if (size <= 0) { p++; continue; }          // not a header: resync
            if (len - p < size) break;                  // wait for the rest
            int h1 = buf[p + 1] & 0xFF, h2 = buf[p + 2] & 0xFF;
            int ver = (h1 >> 3) & 3;
            int sr = SR1[(h2 >> 2) & 3] >> (ver == 3 ? 0 : ver == 2 ? 1 : 2);
            sink.frame(buf, p, size, sr, ver == 3 ? 1152 : 576);
            frames++;
            p += size;
        }
        System.arraycopy(buf, p, buf, 0, len - p);
        len -= p;
    }

    /** Length of the Layer III frame starting at p, or 0 if p is not a valid header. */
    static int frameSize(byte[] b, int p) {
        int h0 = b[p] & 0xFF, h1 = b[p + 1] & 0xFF, h2 = b[p + 2] & 0xFF;
        if (h0 != 0xFF || (h1 & 0xE0) != 0xE0) return 0;
        int ver = (h1 >> 3) & 3;                    // 3 = MPEG-1, 2 = MPEG-2, 0 = MPEG-2.5
        int layer = (h1 >> 1) & 3;                  // 1 = Layer III
        if (ver == 1 || layer != 1) return 0;
        int bri = h2 >> 4, sri = (h2 >> 2) & 3, pad = (h2 >> 1) & 1;
        if (bri == 0 || bri == 15 || sri == 3) return 0;
        int sr = SR1[sri] >> (ver == 3 ? 0 : ver == 2 ? 1 : 2);
        int br = (ver == 3 ? BR1 : BR2)[bri] * 1000;
        return (ver == 3 ? 144 : 72) * br / sr + pad;
    }
}
