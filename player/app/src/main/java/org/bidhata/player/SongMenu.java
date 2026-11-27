package org.bidhata.player;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Locale;

/** Long-press on a song: favourite, stars, what the file is, and its album/artist/folder. */
final class SongMenu {

    private SongMenu() { }

    /** changed runs (main thread) after the heart or stars changed, so lists can redraw. */
    static void show(final Activity a, final Track t, final Runnable changed) {
        View v = LayoutInflater.from(a).inflate(R.layout.library_song_menu, null);
        ((TextView) v.findViewById(R.id.title)).setText(t.title);
        ((TextView) v.findViewById(R.id.sub)).setText(t.artist.isEmpty() ? t.extension() : t.subtitle());
        Art.into(a, (ImageView) v.findViewById(R.id.cover), t, 128, R.drawable.a_music);

        final AlertDialog d = new AlertDialog.Builder(a, R.style.Theme_Player_Dialog).setView(v)
                .setNegativeButton(R.string.close, null).create();
        d.setCanceledOnTouchOutside(true);

        final ImageButton fav = (ImageButton) v.findViewById(R.id.fav);
        showFav(a, fav, Library.isFavourite(t));
        fav.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View b) {
                boolean on = !Library.isFavourite(t);
                Library.setFavourite(a, t, on);
                showFav(a, fav, on);
                if (changed != null) changed.run();
            }
        });

        final LinearLayout stars = (LinearLayout) v.findViewById(R.id.stars);
        int dp48 = Math.round(48 * a.getResources().getDisplayMetrics().density);
        for (int i = 1; i <= 5; i++) {
            final int n = i;
            ImageButton s = new ImageButton(a);
            s.setBackgroundResource(R.drawable.round_btn);
            s.setContentDescription(a.getString(R.string.lib_rate, n));
            s.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View b) {
                    // tapping the current rating again clears it
                    int r = Library.rating(t) == n ? 0 : n;
                    Library.setRating(a, t, r);
                    showStars(stars, r);
                    if (changed != null) changed.run();
                }
            });
            stars.addView(s, new LinearLayout.LayoutParams(dp48, dp48));
        }
        showStars(stars, Library.rating(t));

        final TextView details = (TextView) v.findViewById(R.id.details);
        details.setText(details(a, t, -1));
        // play count is a database read: fill it in when it arrives
        final Context app = a.getApplicationContext();
        LibraryDb.io.execute(new Runnable() {
            @Override public void run() {
                final int plays = History.playCount(app, t);
                a.runOnUiThread(new Runnable() {
                    @Override public void run() { details.setText(details(a, t, plays)); }
                });
            }
        });

        LinearLayout actions = (LinearLayout) v.findViewById(R.id.actions);
        // queue actions first: they are what a long-press is most often for
        final java.util.List<Track> one = java.util.Collections.singletonList(t);
        run(a, actions, a.getString(R.string.queue_play_next), d, new Runnable() {
            @Override public void run() { PlaybackService s = PlaybackService.get(); if (s != null) s.playNext(one); }
        });
        run(a, actions, a.getString(R.string.queue_add_to_queue), d, new Runnable() {
            @Override public void run() { PlaybackService s = PlaybackService.get(); if (s != null) s.addToQueue(one); }
        });
        run(a, actions, a.getString(R.string.queue_add_to_playlist), d, new Runnable() {
            @Override public void run() { QueueMenu.addToPlaylist(a, one); }
        });
        if (t.albumId > 0) {
            Library.Group g = new Library.Group(t.album, t.albumArtist.isEmpty() ? t.artist : t.albumArtist);
            g.tracks.addAll(Library.coverTracks(t.albumId));
            action(a, actions, a.getString(R.string.lib_open_album), d, g);
        }
        if (!t.artist.isEmpty()) {
            Library.Group g = new Library.Group(t.artist, null);
            for (Track x : Library.songs()) if (x.artist.equalsIgnoreCase(t.artist)) g.tracks.add(x);
            action(a, actions, a.getString(R.string.lib_open_artist), d, g);
        }
        Library.Group f = new Library.Group(Library.folderLabel(a, t.folder()), t.folder());
        for (Track x : Library.songs()) if (x.folder().equals(t.folder())) f.tracks.add(x);
        action(a, actions, a.getString(R.string.lib_open_folder), d, f);
        d.show();
    }

    private static void action(final Activity a, LinearLayout parent, String label, final AlertDialog d,
                               final Library.Group g) {
        if (g.tracks.isEmpty()) return;
        TextView row = (TextView) LayoutInflater.from(a).inflate(R.layout.library_action_row, parent, false);
        row.setText(label);
        row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                d.dismiss();
                GroupActivity.open(a, g);
            }
        });
        parent.addView(row);
    }

    private static void run(final Activity a, LinearLayout parent, String label, final AlertDialog d, final Runnable r) {
        TextView row = (TextView) LayoutInflater.from(a).inflate(R.layout.library_action_row, parent, false);
        row.setText(label);
        row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { d.dismiss(); r.run(); }
        });
        parent.addView(row);
    }

    private static void showFav(Context c, ImageButton b, boolean on) {
        b.setImageResource(on ? R.drawable.lib_heart : R.drawable.lib_heart_off);
        b.setContentDescription(c.getString(on ? R.string.lib_unfavourite : R.string.lib_favourite));
    }

    private static void showStars(LinearLayout stars, int r) {
        for (int i = 0; i < stars.getChildCount(); i++) {
            ((ImageButton) stars.getChildAt(i)).setImageResource(i < r ? R.drawable.lib_star : R.drawable.lib_star_off);
        }
    }

    /** "MP3 · 48 kHz · 16-bit · 320 kbps · 7.4 MB", then the path and play count. */
    static String details(Context c, Track t, int plays) {
        StringBuilder b = new StringBuilder(t.format.isEmpty() ? t.extension() : t.format.toUpperCase(Locale.ROOT));
        if (t.sampleRate > 0) b.append(" · ").append(khz(t.sampleRate));
        if (t.bitDepth > 0) b.append(" · ").append(t.bitDepth).append("-bit");
        if (t.bitrate > 0) b.append(" · ").append(t.bitrate).append(" kbps");
        if (t.sizeBytes > 0) b.append(String.format(Locale.ROOT, " · %.1f MB", t.sizeBytes / 1048576f));
        if (t.durationMs > 0) b.append(" · ").append(NowPlayingActivity.time(t.durationMs));
        if (t.year > 0) b.append('\n').append(t.year);
        if (!t.genre.isEmpty()) b.append(t.year > 0 ? " · " : "\n").append(t.genre);
        b.append('\n').append(t.path);
        if (plays == 1) b.append('\n').append(c.getString(R.string.lib_details_played_once));
        else if (plays > 1) b.append('\n').append(c.getString(R.string.lib_details_plays, plays));
        return b.toString();
    }

    private static String khz(int hz) {
        return hz % 1000 == 0 ? hz / 1000 + " kHz" : String.format(Locale.ROOT, "%.1f kHz", hz / 1000f);
    }
}
