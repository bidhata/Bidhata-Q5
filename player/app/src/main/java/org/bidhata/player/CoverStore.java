package org.bidhata.player;

import android.content.Context;

import java.io.File;

/**
 * Where covers live, so features agree. Look-up order for a song (Art does this):
 *   1. a cover the user picked or downloaded:  downloaded(c, albumKey(t))
 *   2. the file's own embedded cover (cached): embeddedCache(c, t)
 *   3. Android's album art
 */
final class CoverStore {
    private CoverStore() { }

    /** Album identity independent of Android's album ids: "artist|album", or the folder for untagged files. */
    static String albumKey(Track t) {
        String a = t.album.isEmpty() || t.album.equals(new File(t.folder()).getName()) ? t.folder() : t.album;
        return (t.artist + "|" + a).toLowerCase(java.util.Locale.ROOT);
    }

    private static File dir(Context c, String sub) {
        File d = new File(c.getFilesDir(), sub);
        d.mkdirs();
        return d;
    }

    static String safe(String key) { return Integer.toHexString(key.hashCode()) + "_" + key.length(); }

    /** Cover chosen by the user or downloaded (Tools feature writes it, Art reads it). */
    static File downloaded(Context c, String albumKey) { return new File(dir(c, "covers"), safe(albumKey) + ".jpg"); }

    /** The file's embedded cover, extracted once (Library feature writes it). */
    static File embeddedCache(Context c, Track t) { return new File(dir(c, "embedded"), safe(t.path) + ".img"); }
}
