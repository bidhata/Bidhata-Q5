package org.bidhata.player;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.os.Bundle;
import android.provider.MediaStore;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Songs that are probably the same, grouped, with their paths. Nothing is deleted unless the user
 * opens one copy, asks to delete it and confirms.
 */
public class DuplicatesActivity extends Activity {

    private final List<Object> rows = new ArrayList<>();
    private final Adapter adapter = new Adapter();
    private TextView note;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.addView(Rows.topBar(this, page, getString(R.string.lib_duplicates)));
        ListView list = new ListView(this);
        list.setDivider(null);
        list.setFastScrollEnabled(true);
        LayoutInflater inf = LayoutInflater.from(this);
        note = new TextView(this);
        int dp = Math.round(getResources().getDisplayMetrics().density);
        note.setPadding(16 * dp, 0, 16 * dp, 8 * dp);
        note.setTextColor(getColor(R.color.text_dim));
        note.setTextSize(13);
        note.setText(R.string.lib_dupes_working);
        list.addHeaderView(note, null, false);
        list.setAdapter(adapter);
        list.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override public void onItemClick(AdapterView<?> p, View v, int pos, long id) {
                Object o = p.getItemAtPosition(pos);
                if (o instanceof Track) details((Track) o);
            }
        });
        page.addView(list, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        setContentView(page);
        find();
    }

    private void find() {
        final Context app = getApplicationContext();
        new Thread(new Runnable() {
            @Override public void run() {
                Library.load(app);
                final List<List<Track>> groups = Library.duplicates();
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (isFinishing()) return;
                        rows.clear();
                        for (List<Track> g : groups) {
                            rows.add(g.get(0).title + "  ·  " + getString(R.string.lib_dupes_group, g.size()));
                            rows.addAll(g);
                        }
                        note.setText(groups.isEmpty() ? R.string.lib_dupes_none : R.string.lib_dupes_intro);
                        adapter.notifyDataSetChanged();
                    }
                });
            }
        }, "duplicates").start();
    }

    private void details(final Track t) {
        new AlertDialog.Builder(this, R.style.Theme_Player_Dialog)
                .setTitle(t.title)
                .setMessage(SongMenu.details(this, t, -1))
                .setPositiveButton(R.string.play, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        PlaybackService s = PlaybackService.get();
                        if (s != null) s.play(Collections.singletonList(t), 0);
                    }
                })
                .setNeutralButton(R.string.lib_delete_file, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) { confirmDelete(t); }
                })
                .setNegativeButton(R.string.close, null)
                .show()
                .setCanceledOnTouchOutside(true);
    }

    private void confirmDelete(final Track t) {
        if (Cue.range(t) != null) {
            // its file is the whole album's audio: deleting it would remove every track
            new AlertDialog.Builder(this, R.style.Theme_Player_Dialog)
                    .setMessage(R.string.lib_delete_cue_track)
                    .setNegativeButton(R.string.close, null)
                    .show()
                    .setCanceledOnTouchOutside(true);
            return;
        }
        new AlertDialog.Builder(this, R.style.Theme_Player_Dialog)
                .setTitle(R.string.lib_delete_confirm_title)
                .setMessage(getString(R.string.lib_delete_confirm, t.path))
                .setPositiveButton(R.string.lib_delete, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) { delete(t); }
                })
                .setNegativeButton(R.string.lib_cancel, null)
                .show()
                .setCanceledOnTouchOutside(true);
    }

    private void delete(final Track t) {
        final Context app = getApplicationContext();
        new Thread(new Runnable() {
            @Override public void run() {
                final boolean ok = new File(t.path).delete();
                if (ok) {
                    app.getContentResolver().delete(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                            MediaStore.Audio.Media.DATA + " = ?", new String[] {t.path});
                    Library.removed(app, t.path);
                }
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        Toast.makeText(app, ok ? R.string.lib_deleted : R.string.lib_delete_failed, Toast.LENGTH_LONG).show();
                        if (ok && !isFinishing()) find();
                    }
                });
            }
        }, "delete").start();
    }

    /** "SD card/Music/Old" instead of "/storage/1F23-1E3C/Music/Old". */
    private String where(Track t) {
        String f = t.folder(), root = Library.volumeRoot(t.path);
        if ("/".equals(root)) return f;
        return Library.folderLabel(this, root) + f.substring(root.length());
    }

    private final class Adapter extends BaseAdapter {
        @Override public int getCount() { return rows.size(); }
        @Override public Object getItem(int i) { return rows.get(i); }
        @Override public long getItemId(int i) { return i; }
        @Override public int getViewTypeCount() { return 2; }
        @Override public int getItemViewType(int i) { return rows.get(i) instanceof String ? 0 : 1; }
        @Override public boolean isEnabled(int i) { return rows.get(i) instanceof Track; }

        @Override
        public View getView(int i, View convert, ViewGroup parent) {
            Object o = rows.get(i);
            if (o instanceof String) {
                TextView v = (TextView) (convert != null ? convert
                        : LayoutInflater.from(DuplicatesActivity.this).inflate(R.layout.library_section, parent, false));
                v.setText((String) o);
                return v;
            }
            Track t = (Track) o;
            View v = Rows.recycle(DuplicatesActivity.this, convert, parent, R.layout.row_item);
            Rows.Holder h = (Rows.Holder) v.getTag();
            h.title.setText(t.path.substring(t.path.lastIndexOf('/') + 1));
            String quality = t.bitrate > 0 ? " · " + t.bitrate + " kbps" : "";
            h.sub.setText(where(t) + " · " + NowPlayingActivity.time(t.durationMs) + " · " + t.extension() + quality);
            Art.into(DuplicatesActivity.this, h.cover, t, 128, R.drawable.a_music);
            return v;
        }
    }
}
