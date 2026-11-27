package org.bidhata.player;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.TextView;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Edits the tags of one song, or the shared tags of many (an album or a folder).
 * Reading and writing go through the engine (lofty) on a background thread; afterwards the
 * media database rescans the files so the library shows the new names.
 *
 * With several songs, a field that differs between them starts empty and is left alone unless
 * you type something; whatever you type is written to every song.
 */
public class TagEditorActivity extends Activity {

    static final String EXTRA_PATHS = "paths", EXTRA_PATHS_FILE = "paths_file";

    /** the editable keys, exactly as Engine.readTags names them */
    private static final String[] KEYS = { "title", "artist", "album", "album_artist", "genre", "year", "track_number", "disc_number" };
    private static final int[] LABELS = {
        R.string.tools_tag_title, R.string.tools_tag_artist, R.string.tools_tag_album, R.string.tools_tag_album_artist,
        R.string.tools_tag_genre, R.string.tools_tag_year, R.string.tools_tag_track, R.string.tools_tag_disc,
    };

    private final Handler main = new Handler(Looper.getMainLooper());
    private String[] paths;
    private boolean multi;
    private final EditText[] fields = new EditText[KEYS.length];
    /** what each field showed after loading: a change means "write this" */
    private final String[] initial = new String[KEYS.length];
    private TextView status, save;
    private View busy;
    private CheckBox perFile;
    private boolean working;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        paths = getIntent().getStringArrayExtra(EXTRA_PATHS);
        String list = getIntent().getStringExtra(EXTRA_PATHS_FILE);
        if (paths == null && list != null) {
            try {
                String all = new String(ToolsHttp.readAll(new java.io.FileInputStream(list), 16 * 1024 * 1024), "UTF-8");
                paths = all.isEmpty() ? null : all.split("\n");
            } catch (java.io.IOException ignored) { }
        }
        if (paths == null || paths.length == 0) { finish(); return; }
        multi = paths.length > 1;
        setContentView(R.layout.tools_tag_editor);
        Tools.back(this);

        ((TextView) findViewById(R.id.page_title)).setText(R.string.tools_tag_editor);
        ((TextView) findViewById(R.id.what)).setText(multi
                ? getString(R.string.tools_n_songs_in, paths.length, new File(paths[0]).getParentFile().getName())
                : new File(paths[0]).getName());
        status = (TextView) findViewById(R.id.status);
        save = (TextView) findViewById(R.id.save);
        busy = findViewById(R.id.busy);
        perFile = (CheckBox) findViewById(R.id.per_file);

        ViewGroup box = (ViewGroup) findViewById(R.id.fields);
        LayoutInflater inf = LayoutInflater.from(this);
        for (int i = 0; i < KEYS.length; i++) {
            View row = inf.inflate(R.layout.tools_field, box, false);
            ((TextView) row.findViewById(R.id.label)).setText(LABELS[i]);
            EditText f = (EditText) row.findViewById(R.id.field);
            f.setContentDescription(getString(LABELS[i]));
            if (isNumber(KEYS[i])) f.setInputType(InputType.TYPE_CLASS_NUMBER);
            else f.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
            fields[i] = f;
            // one title or track number for a whole album makes no sense
            if (multi && (KEYS[i].equals("title") || KEYS[i].equals("track_number"))) row.setVisibility(View.GONE);
            box.addView(row);
        }
        fields[KEYS.length - 1].setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);

        TextView fill = (TextView) findViewById(R.id.fill);
        if (multi) {
            fill.setVisibility(View.GONE);
            perFile.setVisibility(View.VISIBLE);
        } else {
            fill.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { fillFromName(); }
            });
        }
        save.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { confirmSave(); }
        });
        load();
    }

    private static boolean isNumber(String key) {
        return key.equals("year") || key.equals("track_number") || key.equals("disc_number");
    }

    private void setWorking(boolean on, int message) {
        working = on;
        busy.setVisibility(on ? View.VISIBLE : View.GONE);
        save.setEnabled(!on);
        save.setAlpha(on ? 0.5f : 1f);
        status.setText(message == 0 ? "" : getString(message));
    }

    // ---- loading ----

    private void load() {
        setWorking(true, R.string.tools_reading);
        final String[] p = paths;
        new Thread(new Runnable() {
            @Override public void run() {
                final List<JSONObject> tags = new ArrayList<>();
                String err = null;
                for (String path : p) {
                    JSONObject o = parse(Engine.readTags(path));
                    if (o == null || o.has("error")) {
                        err = o == null ? getString(R.string.tools_unreadable) : Tools.str(o, "error");
                        o = new JSONObject();
                    }
                    tags.add(o);
                }
                final String format = multi ? null : formatLine(p[0]);
                final String error = err;
                main.post(new Runnable() {
                    @Override public void run() { if (!isFinishing()) loaded(tags, format, error); }
                });
            }
        }, "tag-read").start();
    }

    private static JSONObject parse(String json) {
        if (json == null) return null;
        try { return new JSONObject(json); } catch (JSONException e) { return null; }
    }

    /** "FLAC · 44.1 kHz · 16-bit · 912 kbps" */
    private static String formatLine(String path) {
        JSONObject m = parse(Engine.fileMetadata(path));
        if (m == null) return null;
        List<String> parts = new ArrayList<>();
        String f = Tools.str(m, "format");
        if (!f.isEmpty()) parts.add(f.toUpperCase(Locale.ROOT));
        double sr = m.optDouble("sampleRate", 0);
        if (sr > 0) parts.add(String.format(Locale.US, sr % 1000 == 0 ? "%.0f kHz" : "%.1f kHz", sr / 1000));
        int bits = m.optInt("bitDepth", 0);
        if (bits > 0) parts.add(bits + "-bit");
        int kbps = m.optInt("bitrate", 0);
        if (kbps > 0) parts.add(kbps + " kbps");
        return parts.isEmpty() ? null : android.text.TextUtils.join(" · ", parts);
    }

    private void loaded(List<JSONObject> tags, String format, String error) {
        for (int i = 0; i < KEYS.length; i++) {
            String common = value(tags.get(0), KEYS[i]);
            boolean same = true;
            for (JSONObject o : tags) if (!value(o, KEYS[i]).equals(common)) { same = false; break; }
            initial[i] = same ? common : "";
            fields[i].setText(initial[i]);
            fields[i].setHint(same ? "" : getString(R.string.tools_various));
        }
        if (format != null) {
            TextView fv = (TextView) findViewById(R.id.format);
            fv.setText(format);
            fv.setVisibility(View.VISIBLE);
        }
        if (!multi) showExtras(tags.get(0));
        setWorking(false, 0);
        if (error != null) status.setText(getString(R.string.tools_read_error, error));
    }

    /** the tag as text; numbers 0 mean "not set" */
    private static String value(JSONObject o, String key) {
        String s = Tools.str(o, key);
        if (isNumber(key) && (s.equals("0") || s.isEmpty())) return "";
        return s;
    }

    private void showExtras(JSONObject o) {
        StringBuilder sb = new StringBuilder();
        String[][] extra = {
            { getString(R.string.tools_tag_date), Tools.str(o, "date") },
            { getString(R.string.tools_tag_label), Tools.str(o, "label") },
            { getString(R.string.tools_tag_copyright), Tools.str(o, "copyright") },
            { getString(R.string.tools_tag_comment), Tools.str(o, "comment") },
        };
        for (String[] e : extra) {
            if (e[1].isEmpty()) continue;
            if (sb.length() > 0) sb.append('\n');
            sb.append(e[0]).append(":  ").append(e[1]);
        }
        if (sb.length() == 0) return;
        TextView v = (TextView) findViewById(R.id.extras);
        v.setText(sb);
        v.setVisibility(View.VISIBLE);
        findViewById(R.id.extras_label).setVisibility(View.VISIBLE);
    }

    // ---- fill from file name ----

    private void fillFromName() {
        ToolsNames.Guess g = ToolsNames.fromPath(paths[0]);
        set("title", g.title);
        if (!g.artist.isEmpty()) set("artist", g.artist);
        if (g.track > 0) set("track_number", String.valueOf(g.track));
        status.setText(R.string.tools_filled);
    }

    private void set(String key, String v) {
        for (int i = 0; i < KEYS.length; i++) if (KEYS[i].equals(key)) fields[i].setText(v);
    }

    // ---- saving ----

    private void confirmSave() {
        if (working) return;
        final java.util.Set<String> busy = Tools.busyPaths();
        boolean touchesPlaying = false;
        for (String p : paths) if (busy.contains(p)) touchesPlaying = true;
        if (!touchesPlaying) { save(); return; }
        Tools.show(new AlertDialog.Builder(this, R.style.Theme_Player_Dialog)
                .setTitle(R.string.tools_playing_title)
                .setMessage(R.string.tools_playing_tags)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.tools_save_anyway, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) { save(); }
                }));
    }

    private void save() {
        final JSONObject common = new JSONObject();
        try {
            for (int i = 0; i < KEYS.length; i++) {
                if (fields[i].getVisibility() != View.VISIBLE || ((View) fields[i].getParent()).getVisibility() != View.VISIBLE) continue;
                String now = fields[i].getText().toString().trim();
                if (now.equals(initial[i])) continue;
                if (isNumber(KEYS[i])) {
                    // the engine can set numbers but not remove them
                    if (now.isEmpty()) { fields[i].setError(getString(R.string.tools_cannot_clear)); fields[i].requestFocus(); return; }
                    int n = ToolsNames.number(now);
                    int max = KEYS[i].equals("year") ? 9999 : 999;
                    if (n <= 0 || n > max) { fields[i].setError(getString(R.string.tools_bad_number)); fields[i].requestFocus(); return; }
                    common.put(KEYS[i], n);
                } else {
                    common.put(KEYS[i], now);
                }
            }
        } catch (JSONException e) {
            return;
        }
        final boolean names = multi && perFile.isChecked();
        if (common.length() == 0 && !names) {
            status.setText(R.string.tools_nothing_changed);
            return;
        }
        setWorking(true, R.string.tools_saving);
        final String[] p = paths;
        final Context app = getApplicationContext();
        new Thread(new Runnable() {
            @Override public void run() {
                final List<String> failed = new ArrayList<>();
                final List<String> done = new ArrayList<>();
                final List<String> tried = new ArrayList<>();
                for (String path : p) {
                    JSONObject f;
                    try {
                        f = new JSONObject(common.toString());
                        if (names) {
                            ToolsNames.Guess g = ToolsNames.fromPath(path);
                            if (!g.title.isEmpty()) f.put("title", g.title);
                            if (!g.artist.isEmpty() && !f.has("artist")) f.put("artist", g.artist);
                            if (g.track > 0) f.put("track_number", g.track);
                        }
                    } catch (JSONException e) {
                        continue;
                    }
                    tried.add(path);
                    String err = write(path, f);
                    if (err == null) {
                        done.add(path);
                        moveCover(app, path, f);
                    } else {
                        failed.add(new File(path).getName() + ": " + err);
                    }
                }
                rescan(app, tried);
                main.post(new Runnable() {
                    @Override public void run() { if (!isFinishing()) saved(done.size(), failed); }
                });
            }
        }, "tag-write").start();
    }

    /**
     * Writes and then reads back: the engine bridge reports success even when lofty could not
     * save, so the read-back is what tells us the tags really landed.
     */
    private String write(String path, JSONObject f) {
        String err = Engine.writeTags(path, f.toString());
        if (err != null) return err;
        JSONObject back = parse(Engine.readTags(path));
        boolean ok = back != null && !back.has("error");
        java.util.Iterator<String> it = f.keys();
        while (ok && it.hasNext()) {
            String k = it.next();
            String want = isNumber(k) ? String.valueOf(f.optInt(k)) : f.optString(k).trim();
            if (!Tools.str(back, k).equals(want)) ok = false;
        }
        if (ok) return null;
        return getString(new File(path).canWrite() ? R.string.tools_not_saved : R.string.tools_read_only);
    }

    /** A cover picked for "artist|album" should follow the song when its artist or album changes. */
    private static void moveCover(Context c, String path, JSONObject f) {
        if (!f.has("artist") && !f.has("album")) return;
        Track old = Tools.track(path);
        if (old == null) return;
        Track now = new Track(old.id, old.path, old.title, f.has("artist") ? f.optString("artist") : old.artist,
                f.has("album") ? f.optString("album") : old.album, old.albumId, old.durationMs);
        File from = CoverStore.downloaded(c, CoverStore.albumKey(old));
        File to = CoverStore.downloaded(c, CoverStore.albumKey(now));
        if (from.exists() && !to.exists() && !from.equals(to)) {
            // copy, not move: other songs of the old album may still use it
            try {
                java.io.FileInputStream in = new java.io.FileInputStream(from);
                java.io.FileOutputStream out = new java.io.FileOutputStream(to);
                try {
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                } finally {
                    in.close();
                    out.close();
                }
            } catch (java.io.IOException ignored) {
                to.delete();
            }
        }
    }

    /** Lets Android's media database pick up the new tags, then refreshes the library once. */
    static void rescan(final Context app, List<String> done) {
        if (done.isEmpty()) return;
        final AtomicInteger left = new AtomicInteger(done.size());
        MediaScannerConnection.scanFile(app, done.toArray(new String[0]), null,
                new MediaScannerConnection.OnScanCompletedListener() {
                    @Override public void onScanCompleted(String path, Uri uri) {
                        if (left.decrementAndGet() == 0) Library.refresh(app, false);
                    }
                });
    }

    private void saved(int ok, List<String> failed) {
        setWorking(false, 0);
        if (failed.isEmpty()) {
            status.setText(getResources().getQuantityString(R.plurals.tools_saved, ok, ok));
            for (int i = 0; i < KEYS.length; i++) initial[i] = fields[i].getText().toString().trim();
            perFile.setChecked(false);
            return;
        }
        status.setText(getString(R.string.tools_saved_some, ok, failed.size()));
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < failed.size() && i < 20; i++) sb.append(failed.get(i)).append("\n\n");
        if (failed.size() > 20) sb.append(getString(R.string.tools_and_more, failed.size() - 20));
        Tools.show(new AlertDialog.Builder(this, R.style.Theme_Player_Dialog)
                .setTitle(R.string.tools_save_failed)
                .setMessage(sb.toString().trim())
                .setPositiveButton(android.R.string.ok, null));
    }
}
