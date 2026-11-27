package org.bidhata.player;

import android.graphics.Bitmap;

/**
 * The soft background of Now playing: the cover shrunk to a few pixels and stretched back
 * (bilinear, so it looks blurred), faintly tinted with the album colour and kept dark enough
 * that dim text stays readable on any part of it. Without a cover: a faint glow of the colour.
 */
final class Backdrop {
    private Backdrop() { }

    /** tint 0 = none. Null when there is nothing to show (no cover and no colour). */
    static Bitmap make(Bitmap art, int tint) {
        final int w = 12, h = 20;
        int[] px = new int[w * h];
        if (art != null) {
            Bitmap tiny = Bitmap.createScaledBitmap(art, w, h, true);
            tiny.getPixels(px, 0, w, 0, 0, w, h);
            if (tiny != art) tiny.recycle();
            for (int i = 0; i < px.length; i++) {
                int p = tint != 0 ? CoverColors.mix(px[i], tint, 0.25f) : px[i];
                px[i] = CoverColors.capLuminance(CoverColors.mix(p, 0xFF000000, 0.35f));
            }
        } else if (tint != 0) {
            // a glow from behind the record, fading out toward the bottom and the sides
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    float dx = (x - (w - 1) / 2f) / w, dy = (y - h * 0.32f) / h;
                    float k = Math.max(0f, 1f - (float) Math.sqrt(dx * dx * 2.2f + dy * dy * 3f));
                    px[y * w + x] = CoverColors.capLuminance(CoverColors.mix(0xFF121212, tint, 0.30f * k));
                }
            }
        } else {
            return null;
        }
        Bitmap small = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888);
        Bitmap soft = Bitmap.createScaledBitmap(small, w * 4, h * 4, true);
        if (soft != small) small.recycle();
        return soft;
    }
}
