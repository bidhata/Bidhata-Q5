package org.bidhata.player;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Environment;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.Collator;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/** Files handed to us by a file manager ("Open with"): find the real path, build the queue. */
final class OpenWith {
    private OpenWith() { }

    static final class Result {
        final List<Track> tracks = new ArrayList<>();
        int start;
    }

    /**
     * A path the engine can open. file:// as is; content:// through the media database column,
     * the documents provider id, or a path hidden in the URI; failing all that the file is
     * copied into the cache (one file at a time). Background thread.
     */
    static String localPath(Context c, Uri u) {
        if (u == null) return null;
        String scheme = u.getScheme();
        if (scheme == null || "file".equals(scheme)) return u.getPath();
        if (!"content".equals(scheme)) return null;
        String p = dataColumn(c, u);
        if (p != null && new File(p).isFile()) return p;
        try {
            if (DocumentsContract.isDocumentUri(c, u)
                    && "com.android.externalstorage.documents".equals(u.getAuthority())) {
                String[] id = DocumentsContract.getDocumentId(u).split(":", 2);
                if (id.length == 2) {
                    File f = "primary".equalsIgnoreCase(id[0])
                            ? new File(Environment.getExternalStorageDirectory(), id[1])
                            : new File("/storage/" + id[0], id[1]);
                    if (f.isFile()) return f.getPath();
                }
            }
        } catch (RuntimeException ignored) {
            // not a document URI after all
        }
        // many file managers put the path into the URI: content://their.app/storage/emulated/0/...
        String path = u.getPath();
        if (path != null) {
            String[] seg = path.split("/");
            for (int i = 1; i < seg.length; i++) {
                StringBuilder b = new StringBuilder();
                for (int k = i; k < seg.length; k++) b.append('/').append(seg[k]);
                if (new File(b.toString()).isFile()) return b.toString();
            }
        }
        return copyToCache(c, u);
    }

    private static String dataColumn(Context c, Uri u) {
        Cursor cur = null;
        try {
            cur = c.getContentResolver().query(u, new String[] {MediaStore.MediaColumns.DATA}, null, null, null);
            if (cur != null && cur.moveToFirst()) return cur.getString(0);
        } catch (RuntimeException ignored) {
            // the provider has no such column
        } finally {
            if (cur != null) cur.close();
        }
        return null;
    }

    private static final long MAX_COPY = 300L * 1024 * 1024;

    private static String copyToCache(Context c, Uri u) {
        String name = displayName(c, u);
        if (name == null) name = "opened";
        File dir = new File(c.getCacheDir(), "opened");
        // earlier copies go, unless the queue still plays them
        java.util.Set<String> queued = new java.util.HashSet<>();
        PlaybackService s = PlaybackService.get();
        if (s != null) for (Track t : s.queue()) queued.add(t.path);
        File[] old = dir.listFiles();
        if (old != null) for (File f : old) if (!queued.contains(f.getPath())) f.delete();
        dir.mkdirs();
        File out = new File(dir, name.replace('/', '_'));
        try {
            InputStream in = c.getContentResolver().openInputStream(u);
            if (in == null) return null;
            OutputStream os = new FileOutputStream(out);
            try {
                byte[] buf = new byte[64 * 1024];
                int n;
                long total = 0;
                while ((n = in.read(buf)) > 0) {
                    os.write(buf, 0, n);
                    // internal storage is small: don't copy huge files (an app that only hands out
                    // a stream for a multi-GB DSD file); such a file has to be opened from storage
                    if ((total += n) > MAX_COPY) throw new IOException("too large to copy");
                }
            } finally {
                in.close();
                os.close();
            }
            return out.getPath();
        } catch (IOException | SecurityException e) {
            out.delete();
            return null;
        }
    }

    static String displayName(Context c, Uri u) {
        Cursor cur = null;
        try {
            cur = c.getContentResolver().query(u, new String[] {OpenableColumns.DISPLAY_NAME}, null, null, null);
            if (cur != null && cur.moveToFirst()) return cur.getString(0);
        } catch (RuntimeException ignored) {
            // no name offered
        } finally {
            if (cur != null) cur.close();
        }
        String last = u.getLastPathSegment();
        return last != null ? last.substring(last.lastIndexOf('/') + 1) : null;
    }

    /** The queue for an opened file: its whole folder in name order, starting at it. Background thread. */
    static Result resolve(Context c, Uri u, String type) {
        String path = localPath(c, u);
        if (path == null) return null;
        Result r = new Result();
        Map<String, Track> known = Tracks.library(c);
        if (Cue.isCue(path)) {
            Cue.Album a = Cue.parse(path, known);
            if (a != null) r.tracks.addAll(a.tracks);
            return r;
        }
        File file = new File(path);
        File dir = file.getParentFile();
        boolean cached = path.startsWith(c.getCacheDir().getPath());
        File[] all = dir != null && !cached ? dir.listFiles() : null;
        if (all == null) {
            Track t = Tracks.forFile(path, known);
            if (t != null) r.tracks.add(t);
            return r;
        }
        final Collator coll = Collator.getInstance();
        Arrays.sort(all, new Comparator<File>() {
            @Override public int compare(File a, File b) { return coll.compare(a.getName(), b.getName()); }
        });
        boolean found = false;
        for (File f : all) {
            boolean picked = f.getPath().equals(path);
            if (!f.isFile() || !(picked || Tracks.isAudio(f.getName()))) continue;
            Track t = Tracks.forFile(f.getPath(), known);
            if (t == null) continue;
            if (picked) {
                r.start = r.tracks.size();
                found = true;
            }
            r.tracks.add(t);
        }
        if (!found) {
            // a name the folder listing does not match (another spelling of the path): play just it
            r.tracks.clear();
            r.start = 0;
            Track t = Tracks.forFile(path, known);
            if (t != null) r.tracks.add(t);
        }
        return r;
    }
}
