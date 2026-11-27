package org.bidhata.player;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** The .m3u / .m3u8 files in /sdcard/Playlists: open, play, create, rename, delete, import. */
public class PlaylistsActivity extends Activity {

    private final List<File> files = new ArrayList<>();
    private final List<Integer> counts = new ArrayList<>();
    private final Adapter adapter = new Adapter();
    private TextView empty;
    private MiniPlayer mini;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.queue_list_screen);
        PlaybackService.start(this);
        QueueUi.header(this, getString(R.string.queue_playlists));
        QueueUi.action(this, R.drawable.queue_ic_import, R.string.queue_import, v -> pick());
        QueueUi.action(this, R.drawable.queue_ic_add, R.string.queue_new_playlist,
                v -> QueueMenu.askName(this, R.string.queue_new_playlist, "", this::create));
        empty = (TextView) findViewById(R.id.empty);
        ListView list = (ListView) findViewById(R.id.list);
        list.setAdapter(adapter);
        list.setOnItemClickListener((p, v, pos, id) -> open(files.get(pos)));
        list.setOnItemLongClickListener((p, v, pos, id) -> {
            menu(files.get(pos));
            return true;
        });
        mini = new MiniPlayer(this);
    }

    @Override
    protected void onResume() {
        super.onResume();
        mini.resume();
        load();
    }

    @Override
    protected void onPause() {
        mini.pause();
        super.onPause();
    }

    private void load() {
        final Context app = getApplicationContext();
        new Thread(() -> {
            final List<File> f = Playlists.list(app);
            final List<Integer> n = new ArrayList<>();
            for (File x : f) n.add(Playlists.count(x));
            runOnUiThread(() -> {
                files.clear();
                files.addAll(f);
                counts.clear();
                counts.addAll(n);
                adapter.notifyDataSetChanged();
                empty.setText(R.string.queue_playlists_empty);
                empty.setVisibility(f.isEmpty() ? View.VISIBLE : View.GONE);
            });
        }, "playlists").start();
    }

    private void open(File f) {
        startActivity(new Intent(this, PlaylistActivity.class).putExtra(PlaylistActivity.EXTRA_FILE, f.getPath()));
    }

    private void create(final String name) {
        final Context app = getApplicationContext();
        new Thread(() -> {
            File f;
            try {
                f = Playlists.create(app, name);
            } catch (IOException e) {
                f = null;
            }
            final File made = f;
            runOnUiThread(() -> {
                if (made == null) Toast.makeText(app, R.string.queue_name_taken, Toast.LENGTH_SHORT).show();
                else open(made);
            });
        }, "playlist-new").start();
    }

    private void menu(final File f) {
        String[] items = {
            getString(R.string.queue_play), getString(R.string.queue_play_next), getString(R.string.queue_add_to_queue),
            getString(R.string.queue_rename), getString(R.string.queue_delete),
        };
        QueueMenu.show(QueueMenu.dialog(this).setTitle(Playlists.name(f)).setItems(items, (d, which) -> {
            if (which <= 2) withTracks(f, which);
            else if (which == 3) QueueMenu.askName(this, R.string.queue_rename, Playlists.name(f), n -> rename(f, n));
            else confirmDelete(f);
        }).setNegativeButton(R.string.queue_close, null));
    }

    /** 0 play, 1 play next, 2 add to queue */
    private void withTracks(final File f, final int how) {
        final Context app = getApplicationContext();
        new Thread(() -> {
            List<Track> t;
            try {
                Map<String, Track> known = Tracks.library(app);
                t = Playlists.tracks(Playlists.read(f, known));
            } catch (IOException e) {
                t = new ArrayList<>();
            }
            final List<Track> tracks = t;
            runOnUiThread(() -> {
                PlaybackService s = PlaybackService.get();
                if (s == null || tracks.isEmpty()) return;
                if (how == 0) s.play(tracks, 0);
                else if (how == 1) s.playNext(tracks);
                else s.addToQueue(tracks);
            });
        }, "playlist-read").start();
    }

    private void rename(final File f, final String name) {
        final Context app = getApplicationContext();
        new Thread(() -> {
            boolean ok;
            try {
                Playlists.rename(app, f, name);
                ok = true;
            } catch (IOException e) {
                ok = false;
            }
            final boolean done = ok;
            runOnUiThread(() -> {
                if (!done) Toast.makeText(app, R.string.queue_name_taken, Toast.LENGTH_SHORT).show();
                load();
            });
        }, "playlist-rename").start();
    }

    private void confirmDelete(final File f) {
        QueueMenu.show(QueueMenu.dialog(this).setMessage(getString(R.string.queue_delete_q, Playlists.name(f)))
                .setPositiveButton(R.string.queue_delete, (d, w) -> {
                    final Context app = getApplicationContext();
                    new Thread(() -> {
                        Playlists.delete(app, f);
                        runOnUiThread(this::load);
                    }, "playlist-delete").start();
                })
                .setNegativeButton(R.string.queue_cancel, null));
    }

    /** Playlists found elsewhere on the player, in our own list (no system picker to get stuck in). */
    private void pick() {
        final Context app = getApplicationContext();
        new Thread(() -> {
            final List<String> found = Playlists.findElsewhere(app);
            runOnUiThread(() -> {
                if (isFinishing()) return;
                if (found.isEmpty()) {
                    QueueMenu.show(QueueMenu.dialog(this).setTitle(R.string.queue_import).setMessage(R.string.queue_import_hint)
                            .setNegativeButton(R.string.queue_close, null));
                    return;
                }
                String[] names = new String[found.size()];
                for (int i = 0; i < names.length; i++) {
                    File f = new File(found.get(i));
                    String parent = f.getParentFile() != null ? f.getParentFile().getName() : "";
                    names[i] = f.getName() + (parent.isEmpty() ? "" : "  ·  " + parent);
                }
                QueueMenu.show(QueueMenu.dialog(this).setTitle(R.string.queue_import)
                        .setItems(names, (d, which) -> importPlaylist(this, Uri.fromFile(new File(found.get(which))), false))
                        .setNegativeButton(R.string.queue_cancel, null));
            });
        }, "playlists-find").start();
    }

    /** Copies a playlist into the folder; open: show it afterwards. Also used by "Open with". */
    static void importPlaylist(final Activity a, final Uri u, final boolean open) {
        final Context app = a.getApplicationContext();
        new Thread(() -> {
            File f;
            try {
                f = Playlists.importFrom(app, u);
            } catch (IOException | SecurityException e) {
                f = null;
            }
            final File made = f;
            a.runOnUiThread(() -> {
                if (made == null) {
                    Toast.makeText(app, R.string.queue_import_failed, Toast.LENGTH_SHORT).show();
                } else {
                    Toast.makeText(app, app.getString(R.string.queue_imported, Playlists.name(made)), Toast.LENGTH_SHORT).show();
                    if (open) {
                        a.startActivity(new Intent(app, PlaylistActivity.class)
                                .putExtra(PlaylistActivity.EXTRA_FILE, made.getPath()));
                    } else if (a instanceof PlaylistsActivity) {
                        ((PlaylistsActivity) a).load();
                    }
                }
                if (open) a.finish();
            });
        }, "playlist-import").start();
    }

    private final class Adapter extends BaseAdapter {
        @Override public int getCount() { return files.size(); }
        @Override public File getItem(int i) { return files.get(i); }
        @Override public long getItemId(int i) { return i; }

        @Override
        public View getView(int i, View convert, ViewGroup parent) {
            View v = Rows.recycle(PlaylistsActivity.this, convert, parent, R.layout.row_item);
            Rows.Holder h = (Rows.Holder) v.getTag();
            h.title.setText(Playlists.name(files.get(i)));
            h.sub.setText(Rows.count(PlaylistsActivity.this, counts.get(i)));
            h.cover.setTag(null);
            h.cover.setScaleType(ImageView.ScaleType.CENTER);
            h.cover.setImageResource(R.drawable.queue_ic_playlist);
            return v;
        }
    }
}
