package org.bidhata.player;

import android.app.Activity;
import android.content.Context;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/** Favourites, Recently played, Most played and Recently added. */
public class CollectionsActivity extends Activity {

    private static final int LIMIT = 100;
    private static final int[] NAMES = {R.string.lib_favourites, R.string.lib_recently_played,
            R.string.lib_most_played, R.string.lib_recently_added};
    private static final int[] ICONS = {R.drawable.lib_heart_row, R.drawable.lib_recent, R.drawable.lib_most,
            R.drawable.lib_added};

    private final TextView[] subs = new TextView[NAMES.length];
    private MiniPlayer mini;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        ScrollView sv = new ScrollView(this);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        sv.addView(col);
        page.addView(sv, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        LayoutInflater inf = LayoutInflater.from(this);
        page.addView(inf.inflate(R.layout.mini_player, page, false));

        page.addView(Rows.topBar(this, page, getString(R.string.lib_collections)), 0);
        for (int i = 0; i < NAMES.length; i++) {
            final int which = i;
            View row = inf.inflate(R.layout.row_item, col, false);
            ((TextView) row.findViewById(R.id.title)).setText(NAMES[i]);
            subs[i] = (TextView) row.findViewById(R.id.sub);
            ImageView icon = (ImageView) row.findViewById(R.id.cover);
            icon.setScaleType(ImageView.ScaleType.CENTER);
            icon.setImageResource(ICONS[i]);
            row.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { open(which); }
            });
            col.addView(row);
        }
        setContentView(page);
        mini = new MiniPlayer(this);
    }

    /** Off the main thread: the play history is a database query. */
    static List<Track> tracks(Context c, int which) {
        Library.load(c);
        switch (which) {
            case 0: return Library.favourites();
            case 1: return History.recentlyPlayed(c, LIMIT);
            case 2: return History.mostPlayed(c, LIMIT);
            default: return Library.recentlyAdded(LIMIT);
        }
    }

    private void open(final int which) {
        final Context app = getApplicationContext();
        LibraryDb.io.execute(new Runnable() {
            @Override public void run() {
                final List<Track> l = tracks(app, which);
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (isFinishing()) return;
                        if (l.isEmpty()) {
                            subs[which].setText(which == 0 ? R.string.lib_favourites_empty : R.string.lib_collection_empty);
                            return;
                        }
                        Library.Group g = new Library.Group(getString(NAMES[which]), null);
                        g.tracks.addAll(l);
                        GroupActivity.open(CollectionsActivity.this, g);
                    }
                });
            }
        });
    }

    private void counts() {
        final Context app = getApplicationContext();
        LibraryDb.io.execute(new Runnable() {
            @Override public void run() {
                final List<Integer> n = new ArrayList<>();
                for (int i = 0; i < NAMES.length; i++) n.add(tracks(app, i).size());
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        for (int i = 0; i < NAMES.length; i++) {
                            int c = n.get(i);
                            subs[i].setText(c == 0 ? getString(R.string.lib_collection_empty) : Rows.count(CollectionsActivity.this, c));
                        }
                    }
                });
            }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        mini.resume();
        counts(); // a song may have been played or hearted meanwhile
    }

    @Override
    protected void onPause() {
        mini.pause();
        super.onPause();
    }
}
