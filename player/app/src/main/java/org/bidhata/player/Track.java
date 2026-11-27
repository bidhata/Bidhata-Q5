package org.bidhata.player;

/** One song, as Android's media database knows it. */
final class Track {
    final long id;
    final String path;
    final String title;
    final String artist;
    final String album;
    final long albumId;
    final long durationMs;

    Track(long id, String path, String title, String artist, String album, long albumId, long durationMs) {
        this.id = id;
        this.path = path;
        this.title = title != null && !title.isEmpty() ? title : new java.io.File(path).getName();
        this.artist = artist == null || "<unknown>".equals(artist) ? "" : artist;
        this.album = album == null ? "" : album;
        this.albumId = albumId;
        this.durationMs = durationMs;
    }

    /** The folder the file sits in. */
    String folder() {
        int i = path.lastIndexOf('/');
        return i > 0 ? path.substring(0, i) : "/";
    }
}
