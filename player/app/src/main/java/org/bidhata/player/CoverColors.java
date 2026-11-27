package org.bidhata.player;

import android.graphics.Bitmap;

/**
 * A colour taken from the cover, for the play button, progress and a faint backdrop tint.
 * Hue histogram over a 32x32 copy, weighted by how vivid each pixel is; then lightened
 * until it reads clearly on the dark screen (contrast 4.5:1 or better).
 */
final class CoverColors {
    private CoverColors() { }

    static final int AMBER = 0xFFF0841E;
    /** The darkest-allowed backdrop is capped at this luminance (see capLuminance). */
    static final double BACKDROP_MAX_L = 0.022;
    private static final double BG_L = luminance(0xFF121212);

    /** The cover's most vivid colour, ready to use as accent; 0 when the cover is grey. */
    static int fromBitmap(Bitmap b) {
        if (b == null) return 0;
        Bitmap small = Bitmap.createScaledBitmap(b, 32, 32, true);
        int[] px = new int[32 * 32];
        small.getPixels(px, 0, 32, 0, 0, 32, 32);
        if (small != b) small.recycle();
        return fromPixels(px);
    }

    static int fromPixels(int[] px) {
        final int buckets = 36;
        double[] score = new double[buckets], r = new double[buckets], g = new double[buckets], bl = new double[buckets];
        float[] hsv = new float[3];
        int vivid = 0;
        for (int p : px) {
            rgbToHsv(p, hsv);
            float s = hsv[1], v = hsv[2];
            if (s < 0.25f || v < 0.22f) continue; // greys and near-black say nothing
            int k = Math.min(buckets - 1, (int) (hsv[0] / 360f * buckets));
            double w = s * v * v;
            score[k] += w;
            r[k] += w * ((p >> 16) & 0xff);
            g[k] += w * ((p >> 8) & 0xff);
            bl[k] += w * (p & 0xff);
            vivid++;
        }
        if (vivid < px.length / 30) return 0;
        // neighbouring hue buckets count together, so a gradient is one colour, not three
        int best = -1;
        double bestScore = 0;
        for (int k = 0; k < buckets; k++) {
            double s = score[k] + 0.5 * (score[(k + 1) % buckets] + score[(k + buckets - 1) % buckets]);
            if (s > bestScore) { bestScore = s; best = k; }
        }
        if (best < 0 || score[best] <= 0) return 0;
        int c = 0xFF000000 | ((int) (r[best] / score[best]) << 16) | ((int) (g[best] / score[best]) << 8)
                | (int) (bl[best] / score[best]);
        // calm but clearly coloured
        rgbToHsv(c, hsv);
        hsv[1] = Math.max(0.45f, Math.min(0.85f, hsv[1]));
        hsv[2] = Math.max(0.75f, hsv[2]);
        return readable(hsvToRgb(hsv));
    }

    /** A colour for a song without a cover (the vinyl label), stable for its title. */
    static int forTitle(String title) {
        int h = title == null ? 0 : title.hashCode();
        float[] hsv = { (h & 0x7fffffff) % 360, 0.55f, 0.80f };
        return readable(hsvToRgb(hsv));
    }

    /** Mixed toward white until it has 4.5:1 against both the page and the darkest-capped backdrop. */
    static int readable(int c) {
        double floor = Math.max(BG_L, BACKDROP_MAX_L);
        for (int i = 0; i <= 20; i++) {
            int m = mix(c, 0xFFFFFFFF, i / 20f);
            if ((luminance(m) + 0.05) / (floor + 0.05) >= 4.5) return m;
        }
        return 0xFFFFFFFF;
    }

    /** Darkens one pixel so dim text (#8E8E93) still has 4.5:1 on it. */
    static int capLuminance(int p) {
        double l = luminance(p);
        if (l <= BACKDROP_MAX_L) return p;
        // luminance is not linear in the 8-bit values, so step down until it fits
        float f = 1f;
        int out = p;
        while (luminance(out) > BACKDROP_MAX_L && f > 0) {
            f -= 0.04f;
            out = mix(p, 0xFF000000, 1f - Math.max(0, f));
        }
        return out;
    }

    static int mix(int a, int b, float t) {
        int r = (int) (((a >> 16) & 0xff) * (1 - t) + ((b >> 16) & 0xff) * t);
        int g = (int) (((a >> 8) & 0xff) * (1 - t) + ((b >> 8) & 0xff) * t);
        int bl = (int) ((a & 0xff) * (1 - t) + (b & 0xff) * t);
        return 0xFF000000 | (r << 16) | (g << 8) | bl;
    }

    /** WCAG relative luminance. */
    static double luminance(int c) {
        return 0.2126 * lin((c >> 16) & 0xff) + 0.7152 * lin((c >> 8) & 0xff) + 0.0722 * lin(c & 0xff);
    }

    private static double lin(int v) {
        double s = v / 255.0;
        return s <= 0.03928 ? s / 12.92 : Math.pow((s + 0.055) / 1.055, 2.4);
    }

    // own HSV conversion, so this class also runs off-device
    static void rgbToHsv(int c, float[] out) {
        float r = ((c >> 16) & 0xff) / 255f, g = ((c >> 8) & 0xff) / 255f, b = (c & 0xff) / 255f;
        float max = Math.max(r, Math.max(g, b)), min = Math.min(r, Math.min(g, b)), d = max - min;
        float h;
        if (d == 0) h = 0;
        else if (max == r) h = 60 * (((g - b) / d) % 6);
        else if (max == g) h = 60 * ((b - r) / d + 2);
        else h = 60 * ((r - g) / d + 4);
        if (h < 0) h += 360;
        out[0] = h;
        out[1] = max == 0 ? 0 : d / max;
        out[2] = max;
    }

    static int hsvToRgb(float[] hsv) {
        float h = hsv[0] % 360, s = hsv[1], v = hsv[2];
        float c = v * s, x = c * (1 - Math.abs((h / 60) % 2 - 1)), m = v - c;
        float r, g, b;
        if (h < 60) { r = c; g = x; b = 0; }
        else if (h < 120) { r = x; g = c; b = 0; }
        else if (h < 180) { r = 0; g = c; b = x; }
        else if (h < 240) { r = 0; g = x; b = c; }
        else if (h < 300) { r = x; g = 0; b = c; }
        else { r = c; g = 0; b = x; }
        return 0xFF000000 | (Math.round((r + m) * 255) << 16) | (Math.round((g + m) * 255) << 8) | Math.round((b + m) * 255);
    }
}
