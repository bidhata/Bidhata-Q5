package org.bidhata.player;

import java.text.CollationKey;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * One song. The library fills it from the file's own tags where it could read them, otherwise from
 * Android's media database, otherwise from the file name.
 *
 * albumId is the cover identity Art understands: songs of one real album share it, a song without
 * an album tag gets its own (negative) one so it shows its own embedded picture.
 */
final class Track {
    final long id;
    final String path;
    final String title;
    final String artist;
    final String album;
    final long albumId;
    final long durationMs;

    // ---- filled by Library; zero/empty for songs built elsewhere ----
    /** Android's album id, for its album art as the last resort */
    long msAlbumId;
    String albumArtist = "";
    String genre = "";
    String format = "";
    int year, trackNo, discNo, sampleRate, bitDepth, bitrate;
    long sizeBytes, addedMs;
    float rgTrackGain = Float.NaN, rgTrackPeak = Float.NaN, rgAlbumGain = Float.NaN, rgAlbumPeak = Float.NaN;
    /** album is a real tag (not Android's folder-name stand-in) */
    boolean albumChecked;

    // sort and search keys, made once on the loading thread
    CollationKey titleKey, artistKey, albumKey;
    String searchText;

    Track(long id, String path, String title, String artist, String album, long albumId, long durationMs) {
        this.id = id;
        this.path = path;
        this.title = title != null && !title.isEmpty() ? title : prettyName(path);
        this.artist = artist == null || "<unknown>".equals(artist) ? "" : artist;
        this.album = album == null ? "" : album;
        this.albumId = albumId;
        this.msAlbumId = albumId;
        this.durationMs = durationMs;
    }

    /**
     * The line under the title. Untagged files have no artist, and Android files them under an
     * "album" named after their folder: show length and format instead of that noise.
     */
    String subtitle() {
        boolean realAlbum = !album.isEmpty() && (albumChecked || !album.equals(folderName()));
        if (!artist.isEmpty()) return realAlbum ? artist + " · " + album : artist;
        if (realAlbum) return album;
        return NowPlayingActivity.time(durationMs) + " · " + extension();
    }

    String extension() {
        return path.substring(path.lastIndexOf('.') + 1).toUpperCase(Locale.ROOT);
    }

    private String folderName() {
        String f = folder();
        return f.substring(f.lastIndexOf('/') + 1);
    }

    /** The folder the file sits in. */
    String folder() {
        int i = path.lastIndexOf('/');
        return i > 0 ? path.substring(0, i) : "/";
    }

    /** File name without folder and extension. */
    static String baseName(String path) {
        String n = path.substring(path.lastIndexOf('/') + 1);
        int dot = n.lastIndexOf('.');
        return dot > 0 ? n.substring(0, dot) : n;
    }

    // yt-dlp appends " [<11-char video id>]"
    private static final Pattern VIDEO_ID = Pattern.compile("\\s*\\[[A-Za-z0-9_-]{11}]\\s*$");

    /** A readable title for a file without one: "My_Song [nqkzO3n2DVc].mp3" -> "My Song". */
    static String prettyName(String path) {
        String base = baseName(path);
        String s = VIDEO_ID.matcher(base).replaceFirst("");
        s = s.replace('_', ' ').replaceAll("\\s+", " ").trim();
        return s.isEmpty() ? base : s;
    }
}
