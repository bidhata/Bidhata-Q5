package org.bidhata.player;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.AdapterView;
import android.widget.GridView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.util.List;

/** Home of the player: Songs, Albums, Artists and Folders, with the mini player at the bottom. */
public class LibraryActivity extends Activity implements PlaybackService.Listener {

    private static final int[] TABS = {R.string.tab_songs, R.string.tab_albums, R.string.tab_artists, R.string.tab_folders};
    private static final String PREF_TAB = "tab";

    private ListView list;
    private GridView grid;
    private TextView empty;
    private LinearLayout tabs;
    private MiniPlayer mini;
    private Rows.Songs songsAdapter;
    private int tab;
    private boolean loaded;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.activity_library);
        PlaybackService.start(this);
        list = (ListView) findViewById(R.id.list);
        grid = (GridView) findViewById(R.id.grid);
        empty = (TextView) findViewById(R.id.empty);
        tabs = (LinearLayout) findViewById(R.id.tabs);
        mini = new MiniPlayer(this);
        findViewById(R.id.open_more).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { startActivity(new Intent(LibraryActivity.this, MoreActivity.class)); }
        });
        tab = getPreferences(MODE_PRIVATE).getInt(PREF_TAB, 0);
        buildTabs();
        load();
    }

    private void buildTabs() {
        for (int i = 0; i < TABS.length; i++) {
            final int which = i;
            LinearLayout cell = new LinearLayout(this);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setGravity(Gravity.CENTER);
            cell.setBackgroundResource(R.drawable.row_bg);
            TextView label = new TextView(this);
            label.setText(TABS[i]);
            label.setTextSize(14);
            label.setGravity(Gravity.CENTER);
            cell.addView(label, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, 0, 1));
            View line = new View(this);
            line.setBackgroundResource(R.drawable.tab_line);
            int dp = (int) getResources().getDisplayMetrics().density;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(24 * dp, 2 * dp);
            lp.bottomMargin = 6 * dp;
            cell.addView(line, lp);
            cell.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { select(which); }
            });
            tabs.addView(cell, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1));
        }
        styleTabs();
    }

    private void styleTabs() {
        for (int i = 0; i < tabs.getChildCount(); i++) {
            LinearLayout cell = (LinearLayout) tabs.getChildAt(i);
            boolean on = i == tab;
            ((TextView) cell.getChildAt(0)).setTextColor(getColor(on ? R.color.accent : R.color.text_dim));
            cell.getChildAt(1).setVisibility(on ? View.VISIBLE : View.INVISIBLE);
            cell.setSelected(on);
        }
    }

    private void select(int which) {
        tab = which;
        getPreferences(MODE_PRIVATE).edit().putInt(PREF_TAB, tab).apply();
        styleTabs();
        show();
    }

    /** Reads the media database off the main thread, then shows the chosen tab. */
    private void load() {
        new Thread(new Runnable() {
            @Override public void run() {
                Library.load(getApplicationContext());
                runOnUiThread(new Runnable() {
                    @Override public void run() { loaded = true; show(); }
                });
            }
        }, "library").start();
    }

    private void show() {
        if (!loaded) return;
        List<Track> songs = Library.songs();
        if (songs.isEmpty()) {
            empty.setText(R.string.empty);
            empty.setVisibility(View.VISIBLE);
            list.setVisibility(View.GONE);
            grid.setVisibility(View.GONE);
            return;
        }
        empty.setVisibility(View.GONE);
        boolean albums = tab == 1;
        grid.setVisibility(albums ? View.VISIBLE : View.GONE);
        list.setVisibility(albums ? View.GONE : View.VISIBLE);
        songsAdapter = null;
        if (tab == 0) {
            songsAdapter = new Rows.Songs(this, songs);
            markPlaying();
            list.setAdapter(songsAdapter);
            list.setOnItemClickListener(new AdapterView.OnItemClickListener() {
                @Override public void onItemClick(AdapterView<?> p, View v, int pos, long id) {
                    PlaybackService s = PlaybackService.get();
                    if (s != null) s.play(Library.songs(), pos);
                }
            });
        } else if (albums) {
            final List<Library.Group> g = Library.albums();
            grid.setAdapter(new Rows.Groups(this, g, R.layout.cell_album, 0));
            grid.setOnItemClickListener(open(g));
        } else {
            final List<Library.Group> g = tab == 2 ? Library.artists() : Library.folders();
            list.setAdapter(new Rows.Groups(this, g, R.layout.row_item, tab == 3 ? R.drawable.a_files : 0));
            list.setOnItemClickListener(open(g));
        }
    }

    private AdapterView.OnItemClickListener open(final List<Library.Group> groups) {
        return new AdapterView.OnItemClickListener() {
            @Override public void onItemClick(AdapterView<?> p, View v, int pos, long id) {
                GroupActivity.shown = groups.get(pos);
                startActivity(new Intent(LibraryActivity.this, GroupActivity.class));
            }
        };
    }

    private void markPlaying() {
        if (songsAdapter == null) return;
        PlaybackService s = PlaybackService.get();
        Track t = s != null ? s.current() : null;
        long id = t != null ? t.id : -1;
        if (songsAdapter.playingId != id) {
            songsAdapter.playingId = id;
            songsAdapter.notifyDataSetChanged();
        }
    }

    @Override
    public void onPlayerChanged() { markPlaying(); }

    @Override
    protected void onResume() {
        super.onResume();
        mini.resume();
        PlaybackService.addListener(this);
        markPlaying();
    }

    @Override
    protected void onPause() {
        mini.pause();
        PlaybackService.removeListener(this);
        super.onPause();
    }
}
