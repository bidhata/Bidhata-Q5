package org.bidhata.player;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** What the library holds, tag-reading progress, Rescan and the folder deep scan. */
public class LibraryScanActivity extends Activity implements Library.Listener {

    private TextView summary, status;
    private ProgressBar bar;
    private Button rescan, deep;
    private boolean deepRunning;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LayoutInflater inf = LayoutInflater.from(this);
        int dp = Math.round(getResources().getDisplayMetrics().density);
        ScrollView sv = new ScrollView(this);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(0, 0, 0, 16 * dp);
        sv.addView(col);

        col.addView(Rows.topBar(this, col, getString(R.string.lib_scan_title)));
        summary = text(col, 15, R.color.text, 0);
        status = text(col, 13, R.color.text_dim, 4);
        bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setProgressTintList(android.content.res.ColorStateList.valueOf(getColor(R.color.accent)));
        bar.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(getColor(R.color.surface_hi)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 4 * dp);
        lp.setMargins(16 * dp, 12 * dp, 16 * dp, 0);
        col.addView(bar, lp);

        rescan = pill(col, R.string.lib_rescan, true);
        text(col, 13, R.color.text_dim, 8).setText(R.string.lib_rescan_note);
        deep = pill(col, R.string.lib_deep_scan, false);
        text(col, 13, R.color.text_dim, 8).setText(R.string.lib_deep_scan_note);

        rescan.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { Library.refresh(LibraryScanActivity.this, true); }
        });
        deep.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { browse(null); }
        });
        setContentView(sv);
    }

    private TextView text(LinearLayout col, int sp, int color, int topDp) {
        int dp = Math.round(getResources().getDisplayMetrics().density);
        TextView t = new TextView(this);
        t.setTextSize(sp);
        t.setTextColor(getColor(color));
        t.setLineSpacing(0, 1.15f);
        t.setPadding(16 * dp, topDp * dp, 16 * dp, 0);
        col.addView(t);
        return t;
    }

    private Button pill(LinearLayout col, int label, boolean filled) {
        int dp = Math.round(getResources().getDisplayMetrics().density);
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(14);
        b.setStateListAnimator(null);
        b.setBackgroundResource(filled ? R.drawable.pill_accent : R.drawable.pill_outline);
        b.setTextColor(getColor(filled ? R.color.bg : R.color.accent));
        b.setPadding(20 * dp, 0, 20 * dp, 0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, 48 * dp);
        lp.setMargins(16 * dp, 24 * dp, 16 * dp, 0);
        col.addView(b, lp);
        return b;
    }

    private void showSummary() {
        final android.content.Context app = getApplicationContext();
        new Thread(new Runnable() {
            @Override public void run() {
                Library.load(app);
                int songs = Library.songs().size();
                int albums = 0;
                for (Library.Group g : Library.albums(app, Library.ALBUM_NAME)) if (!g.last) albums++;
                int artists = 0;
                for (Library.Group g : Library.artists(app, Library.GROUP_NAME)) if (!g.last) artists++;
                final String s = getString(R.string.lib_scan_summary, songs, albums, artists);
                runOnUiThread(new Runnable() { @Override public void run() { summary.setText(s); } });
            }
        }, "library-summary").start();
    }

    @Override
    public void onLibraryChanged() { showSummary(); }

    @Override
    public void onScanProgress(int done, int total) {
        if (deepRunning) return;
        bar.setVisibility(total > 0 ? View.VISIBLE : View.INVISIBLE);
        bar.setMax(Math.max(1, total));
        bar.setProgress(done);
        status.setText(total > 0 ? getString(R.string.lib_reading_tags, done, total) : getString(R.string.lib_scan_idle));
    }

    // ---- deep scan folder chooser ----

    /** Storage volumes first, then folders inside the chosen one; listing happens off the main thread. */
    private void browse(final File dir) {
        new Thread(new Runnable() {
            @Override public void run() {
                final List<File> sub = new ArrayList<>();
                if (dir == null) {
                    File emulated = new File("/storage/emulated/0");
                    if (emulated.canRead()) sub.add(emulated);
                    File[] vols = new File("/storage").listFiles();
                    if (vols != null) for (File v : vols) {
                        String n = v.getName();
                        if (!n.equals("emulated") && !n.equals("self") && v.canRead()) sub.add(v);
                    }
                } else {
                    File[] all = dir.listFiles();
                    if (all != null) for (File f : all) if (f.isDirectory() && !f.getName().startsWith(".")) sub.add(f);
                    Collections.sort(sub);
                }
                runOnUiThread(new Runnable() { @Override public void run() { if (!isFinishing()) choose(dir, sub); } });
            }
        }, "browse").start();
    }

    private void choose(final File dir, final List<File> sub) {
        List<String> names = new ArrayList<>();
        final List<File> targets = new ArrayList<>();
        if (dir != null) {
            names.add("←  " + getString(R.string.lib_deep_scan_up));
            targets.add(isVolume(dir) ? null : dir.getParentFile());
        }
        for (File f : sub) {
            names.add(dir == null ? label(f) : f.getName());
            targets.add(f);
        }
        AlertDialog.Builder d = new AlertDialog.Builder(this, R.style.Theme_Player_Dialog)
                .setTitle(dir == null ? getString(R.string.lib_storage) : label(dir))
                .setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, names),
                        new DialogInterface.OnClickListener() {
                            @Override public void onClick(DialogInterface di, int which) { browse(targets.get(which)); }
                        })
                .setNegativeButton(R.string.lib_cancel, null);
        if (dir != null) {
            d.setPositiveButton(R.string.lib_deep_scan_here, new DialogInterface.OnClickListener() {
                @Override public void onClick(DialogInterface di, int which) { deepScan(dir); }
            });
        }
        d.show().setCanceledOnTouchOutside(true);
    }

    private static boolean isVolume(File f) {
        return Library.volumeRoot(f.getPath() + "/x").equals(f.getPath());
    }

    /** "SD card/Music" for a folder, "SD card" for a volume. */
    private String label(File f) {
        String p = f.getPath(), root = Library.volumeRoot(p + "/x");
        if ("/".equals(root)) return p;
        return Library.folderLabel(this, root) + p.substring(root.length());
    }

    private void deepScan(File dir) {
        deepRunning = true;
        rescan.setEnabled(false);
        deep.setEnabled(false);
        bar.setVisibility(View.VISIBLE);
        bar.setIndeterminate(true);
        status.setText(getString(R.string.lib_deep_scanning, label(dir)));
        Library.deepScan(this, dir.getPath(), new Library.ResultCallback() {
            @Override public void onResult(int n) {
                deepRunning = false;
                if (isFinishing() || isDestroyed()) return;
                rescan.setEnabled(true);
                deep.setEnabled(true);
                bar.setIndeterminate(false);
                bar.setVisibility(View.INVISIBLE);
                status.setText(n < 0 ? getString(R.string.lib_deep_failed) : getString(R.string.lib_deep_found, n));
            }
        });
    }

    @Override
    protected void onStart() {
        super.onStart();
        Library.addListener(this);
        showSummary();
        if (!deepRunning) onScanProgress(Library.scanDone(), Library.scanTotal());
    }

    @Override
    protected void onStop() {
        Library.removeListener(this);
        super.onStop();
    }

}
