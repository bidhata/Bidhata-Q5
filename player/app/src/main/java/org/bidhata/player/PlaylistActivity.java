package org.bidhata.player;

import android.app.Activity;
import android.content.Context;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** One playlist: play it, reorder or remove songs (saved to its file right away). */
public class PlaylistActivity extends Activity implements PlaybackService.Listener {

    static final String EXTRA_FILE = "file";
    private static final ExecutorService saver = Executors.newSingleThreadExecutor();

    private File file;
    // the playlist's file as the saver thread knows it: a rename and the saves queued after it run
    // in order on that thread, so they must not use the name the screen had when they were queued
    private volatile File saverFile;
    private final List<Playlists.Entry> entries = new ArrayList<>();
    private final Adapter adapter = new Adapter();
    private ListView list;
    private View header;
    private TextView empty;
    private ImageButton editButton;
    private MiniPlayer mini;
    private boolean editing, loaded;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        String path = getIntent().getStringExtra(EXTRA_FILE);
        if (path == null) {
            finish();
            return;
        }
        file = new File(path);
        saverFile = file;
        setContentView(R.layout.queue_list_screen);
        PlaybackService.start(this);
        QueueUi.header(this, Playlists.name(file));
        editButton = QueueUi.action(this, R.drawable.queue_ic_edit, R.string.queue_edit, v -> {
            editing = !editing;
            editButton.setImageResource(editing ? R.drawable.queue_ic_check : R.drawable.queue_ic_edit);
            editButton.setContentDescription(getString(editing ? R.string.queue_done : R.string.queue_edit));
            QueueUi.tint(editButton, editing);
            adapter.notifyDataSetChanged();
        });
        QueueUi.action(this, R.drawable.ic_more, R.string.more, v -> fileMenu());
        list = (ListView) findViewById(R.id.list);
        empty = (TextView) findViewById(R.id.empty);
        header = LayoutInflater.from(this).inflate(R.layout.queue_playlist_header, list, false);
        header.findViewById(R.id.play_all).setOnClickListener(v -> playFrom(-1, false));
        header.findViewById(R.id.shuffle_all).setOnClickListener(v -> playFrom(-1, true));
        list.addHeaderView(header, null, false);
        list.setAdapter(adapter);
        list.setOnItemClickListener((p, v, pos, id) -> { if (!editing) playFrom(pos - 1, false); });
        list.setOnItemLongClickListener((p, v, pos, id) -> {
            menu(pos - 1);
            return true;
        });
        mini = new MiniPlayer(this);
    }

    /** Read on the save thread, after any pending save, so a reload never loses an edit. */
    private void load() {
        final Context app = getApplicationContext();
        final File f = file;
        saver.execute(() -> {
            List<Playlists.Entry> e;
            try {
                e = Playlists.read(f, Tracks.library(app));
            } catch (IOException ex) {
                e = new ArrayList<>();
            }
            final List<Playlists.Entry> got = e;
            runOnUiThread(() -> {
                entries.clear();
                entries.addAll(got);
                loaded = true;
                refresh();
            });
        });
    }

    private void refresh() {
        adapter.notifyDataSetChanged();
        List<Track> tracks = Playlists.tracks(entries);
        int missing = entries.size() - tracks.size();
        String sub = Rows.count(this, entries.size());
        if (!tracks.isEmpty()) sub += " · " + NowPlayingActivity.time(QueueUi.totalMs(tracks, 0));
        if (missing > 0) sub += " · " + getString(R.string.queue_not_found, missing);
        ((TextView) header.findViewById(R.id.sub)).setText(sub);
        ImageView cover = (ImageView) header.findViewById(R.id.cover);
        if (!tracks.isEmpty()) Art.into(this, cover, tracks.get(0).albumId, 320, R.drawable.queue_ic_playlist);
        else {
            cover.setScaleType(ImageView.ScaleType.CENTER);
            cover.setImageResource(R.drawable.queue_ic_playlist);
        }
        header.findViewById(R.id.play_all).setEnabled(!tracks.isEmpty());
        header.findViewById(R.id.shuffle_all).setEnabled(!tracks.isEmpty());
        empty.setText(R.string.queue_playlist_empty);
        empty.setVisibility(loaded && entries.isEmpty() ? View.VISIBLE : View.GONE);
    }

    /** entry < 0: from the top. */
    private void playFrom(int entry, boolean shuffled) {
        PlaybackService s = PlaybackService.get();
        if (s == null) return;
        List<Track> tracks = Playlists.tracks(entries);
        if (tracks.isEmpty()) return;
        if (shuffled) {
            List<Track> l = new ArrayList<>(tracks);
            Collections.shuffle(l);
            s.play(l, 0);
            return;
        }
        if (entry < 0) {
            s.play(tracks, 0);
            return;
        }
        if (entry >= entries.size() || entries.get(entry).track == null) return;
        int at = 0;
        for (int i = 0; i < entry; i++) if (entries.get(i).track != null) at++;
        s.playTapped(tracks, at);
    }

    private void menu(final int i) {
        if (i < 0 || i >= entries.size()) return;
        final Playlists.Entry e = entries.get(i);
        if (e.track == null) {
            QueueMenu.show(QueueMenu.dialog(this).setTitle(e.line)
                    .setItems(new String[] {getString(R.string.queue_remove)}, (d, w) -> removeAt(i))
                    .setNegativeButton(R.string.queue_close, null));
            return;
        }
        String[] items = {
            getString(R.string.queue_play_next), getString(R.string.queue_add_to_queue),
            getString(R.string.queue_move_up), getString(R.string.queue_move_down), getString(R.string.queue_remove),
        };
        QueueMenu.show(QueueMenu.dialog(this).setTitle(e.track.title).setItems(items, (d, which) -> {
            PlaybackService s = PlaybackService.get();
            List<Track> one = Collections.singletonList(e.track);
            if (which == 0 && s != null) s.playNext(one);
            else if (which == 1 && s != null) s.addToQueue(one);
            else if (which == 2) move(i, i - 1);
            else if (which == 3) move(i, i + 1);
            else if (which == 4) removeAt(i);
        }).setNegativeButton(R.string.queue_close, null));
    }

    private void fileMenu() {
        String[] items = {getString(R.string.queue_rename), getString(R.string.queue_delete)};
        QueueMenu.show(QueueMenu.dialog(this).setTitle(Playlists.name(file)).setItems(items, (d, which) -> {
            if (which == 0) QueueMenu.askName(this, R.string.queue_rename, Playlists.name(file), this::rename);
            else confirmDelete();
        }).setNegativeButton(R.string.queue_close, null));
    }

    private void rename(final String name) {
        final Context app = getApplicationContext();
        saver.execute(() -> {
            File to;
            try {
                to = Playlists.rename(app, saverFile, name);
            } catch (IOException e) {
                to = null;
            }
            if (to != null) saverFile = to;
            final File done = to;
            runOnUiThread(() -> {
                if (done == null) {
                    Toast.makeText(app, R.string.queue_name_taken, Toast.LENGTH_SHORT).show();
                    return;
                }
                file = done;
                ((TextView) findViewById(R.id.page_title)).setText(Playlists.name(done));
            });
        });
    }

    private void confirmDelete() {
        QueueMenu.show(QueueMenu.dialog(this).setMessage(getString(R.string.queue_delete_q, Playlists.name(file)))
                .setPositiveButton(R.string.queue_delete, (d, w) -> {
                    final Context app = getApplicationContext();
                    saver.execute(() -> Playlists.delete(app, saverFile));
                    finish();
                })
                .setNegativeButton(R.string.queue_cancel, null));
    }

    private void move(int from, int to) {
        if (from < 0 || to < 0 || from >= entries.size() || to >= entries.size()) return;
        entries.add(to, entries.remove(from));
        save();
    }

    private void removeAt(int i) {
        if (i < 0 || i >= entries.size()) return;
        entries.remove(i);
        save();
    }

    /** Writes in order on one background thread; the screen changes at once. */
    private void save() {
        refresh();
        final Context app = getApplicationContext();
        final List<Playlists.Entry> copy = new ArrayList<>(entries);
        saver.execute(() -> {
            try {
                Playlists.write(app, saverFile, copy);
            } catch (IOException e) {
                runOnUiThread(() -> Toast.makeText(app, R.string.queue_saving_failed, Toast.LENGTH_SHORT).show());
            }
        });
    }

    @Override
    public void onPlayerChanged() { adapter.notifyDataSetChanged(); }

    @Override
    protected void onResume() {
        super.onResume();
        if (mini == null) return;
        mini.resume();
        PlaybackService.addListener(this);
        // songs may have been added from another screen meanwhile
        load();
    }

    @Override
    protected void onPause() {
        if (mini != null) {
            mini.pause();
            PlaybackService.removeListener(this);
        }
        super.onPause();
    }

    private final class Adapter extends BaseAdapter {
        @Override public int getCount() { return entries.size(); }
        @Override public Playlists.Entry getItem(int i) { return entries.get(i); }
        @Override public long getItemId(int i) { return i; }

        @Override
        public View getView(final int i, View convert, ViewGroup parent) {
            View v = Rows.recycle(PlaylistActivity.this, convert, parent, R.layout.queue_row);
            Rows.Holder h = (Rows.Holder) v.getTag();
            Playlists.Entry e = entries.get(i);
            PlaybackService s = PlaybackService.get();
            Track cur = s != null ? s.current() : null;
            if (e.track != null) {
                h.title.setText(e.track.title);
                boolean now = cur != null && cur.id == e.track.id;
                h.title.setTextColor(getColor(now ? R.color.accent : R.color.text));
                h.sub.setText(e.track.subtitle());
            } else {
                String name = e.line.replace('\\', '/');
                h.title.setText(name.substring(name.lastIndexOf('/') + 1));
                h.title.setTextColor(getColor(R.color.text_dim));
                h.sub.setText(R.string.queue_missing_song);
            }
            h.cover.setVisibility(editing ? View.GONE : View.VISIBLE);
            if (!editing) Art.into(PlaylistActivity.this, h.cover, e.track != null ? e.track.albumId : -1, 128, R.drawable.a_music);
            v.findViewById(R.id.edit_box).setVisibility(editing ? View.VISIBLE : View.GONE);
            int dp = Math.round(getResources().getDisplayMetrics().density);
            v.setPadding(v.getPaddingLeft(), 0, editing ? 4 * dp : 16 * dp, 0);
            if (editing) {
                View up = v.findViewById(R.id.up), down = v.findViewById(R.id.down);
                up.setEnabled(i > 0);
                up.setAlpha(i > 0 ? 1f : 0.3f);
                down.setEnabled(i + 1 < getCount());
                down.setAlpha(i + 1 < getCount() ? 1f : 0.3f);
                up.setOnClickListener(x -> move(i, i - 1));
                down.setOnClickListener(x -> move(i, i + 1));
                v.findViewById(R.id.remove).setOnClickListener(x -> removeAt(i));
            }
            return v;
        }
    }
}
