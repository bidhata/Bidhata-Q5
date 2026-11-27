package org.bidhata.voice;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Environment;
import android.view.View;
import android.widget.LinearLayout;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/** A small file browser for .txt and .epub, starting at the storage root (or the last folder). */
public class PickBookActivity extends Activity {
    static final String EXTRA_PATH = "path";
    private File dir;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        String last = Prefs.get(this).getString("pick.dir", null);
        dir = last != null && new File(last).isDirectory() ? new File(last) : Environment.getExternalStorageDirectory();
        show();
    }

    private void show() {
        LinearLayout col = Ui.page(this, getString(R.string.ab_pick_title));
        Ui.note(col, dir.getAbsolutePath());
        final File parent = dir.getParentFile();
        if (parent != null && parent.canRead() && parent.listFiles() != null) {
            Ui.row(col, R.drawable.ic_folder, getString(R.string.ab_up), parent.getAbsolutePath(), new View.OnClickListener() {
                @Override public void onClick(View v) { go(parent); }
            });
        }
        File[] kids = dir.listFiles();
        List<File> list = new ArrayList<File>();
        if (kids != null) {
            for (File f : kids) {
                String n = f.getName().toLowerCase(java.util.Locale.ROOT);
                if (n.startsWith(".")) continue;
                if (f.isDirectory() || n.endsWith(".txt") || n.endsWith(".epub")) list.add(f);
            }
        }
        File[] sorted = list.toArray(new File[0]);
        Arrays.sort(sorted, new Comparator<File>() {
            @Override public int compare(File a, File b) {
                if (a.isDirectory() != b.isDirectory()) return a.isDirectory() ? -1 : 1;
                return a.getName().compareToIgnoreCase(b.getName());
            }
        });
        if (sorted.length == 0) Ui.note(col, getString(R.string.ab_empty));
        for (final File f : sorted) {
            if (f.isDirectory()) {
                Ui.row(col, R.drawable.ic_folder, f.getName(), null, new View.OnClickListener() {
                    @Override public void onClick(View v) { go(f); }
                });
            } else {
                Ui.row(col, R.drawable.ic_book, f.getName(), Ui.size(f.length()), new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        Prefs.get(PickBookActivity.this).edit().putString("pick.dir", dir.getAbsolutePath()).apply();
                        setResult(RESULT_OK, new Intent().putExtra(EXTRA_PATH, f.getAbsolutePath()));
                        finish();
                    }
                });
            }
        }
    }

    private void go(File d) {
        dir = d;
        show();
    }
}
