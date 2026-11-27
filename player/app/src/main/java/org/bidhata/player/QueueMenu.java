package org.bidhata.player;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.ContextWrapper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.WindowManager;
import android.widget.AbsListView;
import android.widget.EditText;
import android.widget.Toast;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The long-press menu for songs and groups: Play next, Add to queue, Add to playlist. Other
 * screens hook it up with one line: QueueMenu.attach(listOrGrid). Also the small dialogs the
 * queue screens share (every one has a Close/Cancel button and closes on a tap outside).
 */
final class QueueMenu {
    private QueueMenu() { }

    interface Named { void done(String name); }

    /** Long-press on a row whose item is a Track or a Library.Group opens the menu. */
    static void attach(final AbsListView list) {
        list.setOnItemLongClickListener((parent, v, pos, id) -> {
            Activity a = activity(list.getContext());
            if (a == null) return false;
            Object o = parent.getItemAtPosition(pos);
            if (o instanceof Track) {
                show(a, Collections.singletonList((Track) o), ((Track) o).title);
                return true;
            }
            if (o instanceof Library.Group) {
                Library.Group g = (Library.Group) o;
                show(a, g.tracks, g.name);
                return true;
            }
            return false;
        });
    }

    static void show(final Activity a, final List<Track> tracks, String title) {
        if (tracks.isEmpty()) return;
        String[] items = {
            a.getString(R.string.queue_play_next), a.getString(R.string.queue_add_to_queue),
            a.getString(R.string.queue_add_to_playlist),
        };
        show(dialog(a).setTitle(title).setItems(items, (d, which) -> {
            if (which == 2) {
                addToPlaylist(a, tracks);
                return;
            }
            PlaybackService.start(a);
            PlaybackService s = PlaybackService.get();
            if (s == null) return;
            if (which == 0) s.playNext(tracks); else s.addToQueue(tracks);
            Toast.makeText(a, which == 0 ? R.string.queue_added_next : R.string.queue_added, Toast.LENGTH_SHORT).show();
        }).setNegativeButton(R.string.queue_close, null));
    }

    /** Pick a playlist (or make a new one) and add the songs at its end. */
    static void addToPlaylist(final Activity a, final List<Track> tracks) {
        final Context app = a.getApplicationContext();
        new Thread(() -> {
            final List<File> files = Playlists.list(app);
            a.runOnUiThread(() -> {
                if (a.isFinishing()) return;
                List<String> names = new ArrayList<>();
                names.add(a.getString(R.string.queue_new_playlist_dots));
                for (File f : files) names.add(Playlists.name(f));
                show(dialog(a).setTitle(R.string.queue_add_to_playlist)
                        .setItems(names.toArray(new String[0]), (d, which) -> {
                            if (which == 0) {
                                askName(a, R.string.queue_new_playlist, "", name -> appendTo(a, null, name, tracks));
                            } else {
                                File f = files.get(which - 1);
                                appendTo(a, f, Playlists.name(f), tracks);
                            }
                        })
                        .setNegativeButton(R.string.queue_cancel, null));
            });
        }, "playlists").start();
    }

    /** file null: create the playlist called name first. */
    private static void appendTo(final Activity a, final File file, final String name, final List<Track> tracks) {
        final Context app = a.getApplicationContext();
        final List<Track> copy = new ArrayList<>(tracks);
        new Thread(() -> {
            int msg;
            String shown = name;
            try {
                File f = file != null ? file : Playlists.create(app, name);
                shown = Playlists.name(f);
                Playlists.append(app, f, copy);
                msg = 0;
            } catch (IOException e) {
                msg = file == null ? R.string.queue_name_taken : R.string.queue_saving_failed;
            }
            final int m = msg;
            final String n = shown;
            a.runOnUiThread(() -> Toast.makeText(app, m == 0 ? app.getString(R.string.queue_added_to, n) : app.getString(m),
                    Toast.LENGTH_SHORT).show());
        }, "playlist-add").start();
    }

    /** A one-line name dialog (new playlist, rename). */
    static void askName(Activity a, int title, String initial, final Named done) {
        View v = LayoutInflater.from(a).inflate(R.layout.queue_name_input, null);
        final EditText e = (EditText) v.findViewById(R.id.name);
        e.setText(initial);
        e.setSelection(e.getText().length());
        AlertDialog d = show(dialog(a).setTitle(title).setView(v)
                .setPositiveButton(initial.isEmpty() ? R.string.queue_create : R.string.queue_rename, (di, w) -> {
                    String n = e.getText().toString().trim();
                    if (!n.isEmpty()) done.done(n);
                })
                .setNegativeButton(R.string.queue_cancel, null));
        if (d.getWindow() != null) d.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
    }

    static AlertDialog.Builder dialog(Context c) { return new AlertDialog.Builder(c, R.style.Theme_Player_Dialog); }

    /** Shows the dialog; a tap outside closes it (the player may have no Back key). */
    static AlertDialog show(AlertDialog.Builder b) {
        AlertDialog d = b.create();
        d.setCanceledOnTouchOutside(true);
        d.show();
        return d;
    }

    private static Activity activity(Context c) {
        while (c instanceof ContextWrapper) {
            if (c instanceof Activity) return (Activity) c;
            c = ((ContextWrapper) c).getBaseContext();
        }
        return null;
    }
}
