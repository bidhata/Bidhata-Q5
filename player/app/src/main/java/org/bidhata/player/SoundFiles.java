package org.bidhata.player;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Environment;
import android.provider.OpenableColumns;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * EQ presets as files in /sdcard/Bidhata/EQ: our JSON (Flick's preset format) and AutoEq's
 * ParametricEQ.txt. File reads and writes happen on a short-lived thread.
 */
final class SoundFiles {
    private SoundFiles() { }

    static final int PICK_TEXT = 4101;
    private static final int MAX_FILE = 256 * 1024;

    static File dir() { return new File(Environment.getExternalStorageDirectory(), "Bidhata/EQ"); }

    /** Called back on the main thread once an import has been applied. */
    interface Done { void run(); }

    // ---- export ----

    static void export(final Activity a, final SoundEq.Preset p) {
        new Thread(() -> {
            String msg;
            File d = dir();
            String base = safeName(p.name);
            try {
                if (!d.isDirectory() && !d.mkdirs()) throw new IOException("mkdirs");
                write(new File(d, base + ".json"), p.toJson().toString(2));
                // parametric curves also as AutoEq text, which most other players read
                if (p.parametric) write(new File(d, base + " ParametricEQ.txt"), SoundEqText.format(p.preamp, p.bands));
                msg = a.getString(R.string.sound_exported, new File(d, base + ".json").getPath());
            } catch (IOException | JSONException e) {
                msg = a.getString(R.string.sound_export_failed, d.getPath());
            }
            final String m = msg;
            a.runOnUiThread(() -> Toast.makeText(a, m, Toast.LENGTH_LONG).show());
        }, "sound-export").start();
    }

    private static String safeName(String n) {
        String s = n.replaceAll("[\\\\/:*?\"<>|]", "_").trim();
        return s.isEmpty() ? "Preset" : s;
    }

    private static void write(File f, String text) throws IOException {
        try (OutputStream out = new FileOutputStream(f)) {
            out.write(text.getBytes(StandardCharsets.UTF_8));
        }
    }

    // ---- import ----

    /** A dialog of the .json and .txt files in Bidhata/EQ. */
    static void importFromFolder(final Activity a, final Done done) {
        File d = dir();
        if (!d.isDirectory()) d.mkdirs();
        File[] all = d.listFiles();
        final List<File> files = new ArrayList<>();
        if (all != null) {
            for (File f : all) {
                String n = f.getName().toLowerCase(Locale.ROOT);
                if (f.isFile() && (n.endsWith(".json") || n.endsWith(".txt"))) files.add(f);
            }
        }
        if (files.isEmpty()) {
            Toast.makeText(a, a.getString(R.string.sound_folder_empty, d.getPath()), Toast.LENGTH_LONG).show();
            return;
        }
        File[] sorted = files.toArray(new File[0]);
        Arrays.sort(sorted, (x, y) -> x.getName().compareToIgnoreCase(y.getName()));
        final String[] names = new String[sorted.length];
        for (int i = 0; i < sorted.length; i++) names[i] = sorted[i].getName();
        final File[] list = sorted;
        SoundUi.show(new AlertDialog.Builder(a, R.style.Theme_Player_Dialog)
                .setTitle(R.string.sound_import_folder)
                .setItems(names, (dlg, which) -> load(a, list[which].getName(), null, list[which], done))
                .setNegativeButton(R.string.sound_cancel, null));
    }

    /** The system file picker for a ParametricEQ.txt; the folder list when there is none. */
    static void pickText(Activity a, Done done) {
        Intent i = new Intent(Intent.ACTION_GET_CONTENT);
        i.setType("text/plain");
        i.addCategory(Intent.CATEGORY_OPENABLE);
        try {
            a.startActivityForResult(i, PICK_TEXT);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(a, R.string.sound_no_picker, Toast.LENGTH_SHORT).show();
            importFromFolder(a, done);
        }
    }

    /** From onActivityResult. */
    static void onPicked(Activity a, Intent data, Done done) {
        if (data == null || data.getData() == null) return;
        Uri uri = data.getData();
        String name = displayName(a, uri);
        load(a, name, uri, null, done);
    }

    private static String displayName(Activity a, Uri uri) {
        try (Cursor c = a.getContentResolver().query(uri, new String[] { OpenableColumns.DISPLAY_NAME }, null, null, null)) {
            if (c != null && c.moveToFirst() && c.getString(0) != null) return c.getString(0);
        } catch (RuntimeException ignored) { }
        String p = uri.getLastPathSegment();
        return p != null ? p.substring(p.lastIndexOf('/') + 1) : "Imported";
    }

    private static void load(final Activity a, final String fileName, final Uri uri, final File file, final Done done) {
        new Thread(() -> {
            String text = null;
            try (InputStream in = uri != null ? a.getContentResolver().openInputStream(uri) : new FileInputStream(file)) {
                text = read(in);
            } catch (IOException | RuntimeException ignored) { }
            final String t = text;
            a.runOnUiThread(() -> apply(a, fileName, t, done));
        }, "sound-import").start();
    }

    private static String read(InputStream in) throws IOException {
        if (in == null) return null;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) {
            out.write(buf, 0, n);
            if (out.size() > MAX_FILE) break;
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    /** Main thread: parse, keep as user presets, and load the first one into the EQ. */
    private static void apply(Activity a, String fileName, String text, Done done) {
        List<SoundEq.Preset> found = new ArrayList<>();
        int skipped = 0;
        if (text != null) {
            String trimmed = text.trim();
            if (trimmed.startsWith("﻿")) trimmed = trimmed.substring(1);
            try {
                if (trimmed.startsWith("[")) {
                    JSONArray arr = new JSONArray(trimmed);
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject o = arr.optJSONObject(i);
                        if (o != null) found.add(SoundEq.Preset.fromJson(o));
                    }
                } else if (trimmed.startsWith("{")) {
                    found.add(SoundEq.Preset.fromJson(new JSONObject(trimmed)));
                } else {
                    SoundEqText.Result r = SoundEqText.parse(text, SoundEq.MAX_BANDS);
                    if (r != null && !r.bands.isEmpty()) {
                        found.add(new SoundEq.Preset(presetName(fileName), r.preamp, r.bands));
                        skipped = r.skipped;
                    }
                }
            } catch (JSONException ignored) { }
        }
        if (found.isEmpty()) {
            Toast.makeText(a, R.string.sound_import_failed, Toast.LENGTH_LONG).show();
            return;
        }
        for (SoundEq.Preset p : found) SoundEq.putUserPreset(a, p);
        SoundEq eq = SoundEq.get(a);
        eq.apply(found.get(0));
        eq.save(a);
        SoundSettings.pushEq(a, eq);
        String name = found.get(0).name;
        Toast.makeText(a, skipped > 0 ? a.getString(R.string.sound_imported_skipped, name, skipped)
                : a.getString(R.string.sound_imported, name), Toast.LENGTH_LONG).show();
        if (done != null && !a.isDestroyed()) done.run();
    }

    /** "Sennheiser HD 600 ParametricEQ.txt" -> "Sennheiser HD 600" */
    static String presetName(String fileName) {
        String n = fileName == null ? "" : fileName;
        int dot = n.lastIndexOf('.');
        if (dot > 0) n = n.substring(0, dot);
        n = n.replaceAll("(?i)[ _-]*parametric[ _-]*eq$", "").trim();
        return n.isEmpty() ? "Imported" : n;
    }
}
