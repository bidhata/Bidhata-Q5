package org.bidhata.player;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.database.ContentObserver;
import android.os.Bundle;
import android.os.Handler;
import android.provider.MediaStore;
import android.view.Gravity;
import android.view.View;
import android.widget.AbsListView;
import android.widget.AdapterView;
import android.widget.GridView;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.util.List;

/** Home of the player: Songs, Albums, Artists and Folders, with the mini player at the bottom. */
public class LibraryActivity extends Activity implements PlaybackService.Listener, Library.Listener {

    private static final int[] TABS = {R.string.tab_songs, R.string.tab_albums, R.string.tab_artists, R.string.tab_folders};
    private static final int[] SORTS = {R.array.lib_sort_songs, R.array.lib_sort_albums, R.array.lib_sort_groups, R.array.lib_sort_groups};
    private static final String PREF_TAB = "tab";

    private ListView list;
    private GridView grid;
    private TextView empty;
    private LinearLayout tabs;
    private ProgressBar scanLine;
    private MiniPlayer mini;
    private Rows.Songs songsAdapter;
    private int tab;
    /** which tab and order the lists show now, to keep the scroll place when only the data changed */
    private int shownTab = -1, shownSort = -1;
    private final Handler handler = new Handler();

    // Android's media database changed while we are on screen (files copied, card inserted)
    private final ContentObserver mediaObserver = new ContentObserver(handler) {
        @Override public void onChange(boolean selfChange) {
            // the scanner reports file by file: wait for it to settle
            handler.removeCallbacks(refresh);
            handler.postDelayed(refresh, 3000);
        }
    };

    private final Runnable refresh = new Runnable() {
        @Override public void run() { Library.refresh(LibraryActivity.this, false); }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.activity_library);
        PlaybackService.start(this);
        list = (ListView) findViewById(R.id.list);
        grid = (GridView) findViewById(R.id.grid);
        empty = (TextView) findViewById(R.id.empty);
        tabs = (LinearLayout) findViewById(R.id.tabs);
        scanLine = (ProgressBar) findViewById(R.id.scan_progress);
        mini = new MiniPlayer(this);
        findViewById(R.id.open_more).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { startActivity(new Intent(LibraryActivity.this, MoreActivity.class)); }
        });
        LinearLayout actions = (LinearLayout) findViewById(R.id.header_actions);
        headerButton(actions, R.drawable.lib_search, R.string.lib_search, new View.OnClickListener() {
            @Override public void onClick(View v) { startActivity(new Intent(LibraryActivity.this, SearchActivity.class)); }
        });
        headerButton(actions, R.drawable.lib_sort, R.string.lib_sort, new View.OnClickListener() {
            @Override public void onClick(View v) { chooseSort(); }
        });
        list.setOnItemLongClickListener(new AdapterView.OnItemLongClickListener() {
            @Override public boolean onItemLongClick(AdapterView<?> p, View v, int pos, long id) {
                if (songsAdapter == null || list.getAdapter() != songsAdapter) {
                    // artists and folders: the queue menu for the whole group
                    Object o = list.getAdapter() != null ? list.getAdapter().getItem(pos) : null;
                    if (!(o instanceof Library.Group)) return false;
                    Library.Group g = (Library.Group) o;
                    QueueMenu.show(LibraryActivity.this, g.tracks, g.name);
                    return true;
                }
                SongMenu.show(LibraryActivity.this, songsAdapter.getItem(pos), new Runnable() {
                    @Override public void run() { songsAdapter.notifyDataSetChanged(); }
                });
                return true;
            }
        });
        grid.setOnItemLongClickListener(new AdapterView.OnItemLongClickListener() {
            @Override public boolean onItemLongClick(AdapterView<?> p, View v, int pos, long id) {
                Object o = grid.getAdapter() != null ? grid.getAdapter().getItem(pos) : null;
                if (!(o instanceof Library.Group)) return false;
                QueueMenu.show(LibraryActivity.this, ((Library.Group) o).tracks, ((Library.Group) o).name);
                return true;
            }
        });
        tab = getPreferences(MODE_PRIVATE).getInt(PREF_TAB, 0);
        buildTabs();
        if (Library.isLoaded()) {
            show();
        } else {
            new Thread(new Runnable() {
                @Override public void run() {
                    Library.load(getApplicationContext());
                    runOnUiThread(new Runnable() { @Override public void run() { show(); } });
                }
            }, "library").start();
        }
    }

    private void headerButton(LinearLayout parent, int icon, int label, View.OnClickListener click) {
        ImageButton b = new ImageButton(this);
        b.setImageResource(icon);
        b.setBackgroundResource(R.drawable.round_btn);
        b.setContentDescription(getString(label));
        b.setOnClickListener(click);
        int px = Math.round(48 * getResources().getDisplayMetrics().density);
        parent.addView(b, new LinearLayout.LayoutParams(px, px));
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

    private int sort() { return Prefs.get(this).getInt("library.sort." + tab, 0); }

    private void chooseSort() {
        new AlertDialog.Builder(this, R.style.Theme_Player_Dialog)
                .setTitle(R.string.lib_sort_by)
                .setSingleChoiceItems(SORTS[tab], sort(), new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        Prefs.get(LibraryActivity.this).edit().putInt("library.sort." + tab, which).apply();
                        d.dismiss();
                        show();
                    }
                })
                .setNegativeButton(R.string.lib_cancel, null)
                .show()
                .setCanceledOnTouchOutside(true);
    }

    private void show() {
        if (!Library.isLoaded()) return;
        List<Track> all = Library.songs();
        if (all.isEmpty()) {
            empty.setText(R.string.empty);
            empty.setVisibility(View.VISIBLE);
            list.setVisibility(View.GONE);
            grid.setVisibility(View.GONE);
            shownTab = -1;
            return;
        }
        empty.setVisibility(View.GONE);
        boolean albums = tab == 1;
        AbsListView view = albums ? grid : list;
        grid.setVisibility(albums ? View.VISIBLE : View.GONE);
        list.setVisibility(albums ? View.GONE : View.VISIBLE);
        int sort = sort();
        // same tab and order, new data (tags arrived): stay where the user was
        boolean same = shownTab == tab && shownSort == sort;
        int first = same ? view.getFirstVisiblePosition() : 0;
        View top = same ? view.getChildAt(0) : null;
        int offset = top != null ? top.getTop() - view.getPaddingTop() : 0;
        shownTab = tab;
        shownSort = sort;

        songsAdapter = null;
        if (tab == 0) {
            final List<Track> songs = Library.sortedSongs(sort);
            songsAdapter = new Rows.Songs(this, songs);
            songsAdapter.sections(sort == Library.SONG_TITLE ? Rows.BY_TITLE : sort == Library.SONG_ARTIST
                    ? Rows.BY_ARTIST : sort == Library.SONG_ALBUM ? Rows.BY_ALBUM : Rows.BY_NONE);
            markPlaying();
            list.setAdapter(songsAdapter);
            list.setOnItemClickListener(new AdapterView.OnItemClickListener() {
                @Override public void onItemClick(AdapterView<?> p, View v, int pos, long id) {
                    PlaybackService s = PlaybackService.get();
                    if (s != null) s.playTapped(songs, pos);
                }
            });
        } else if (albums) {
            List<Library.Group> g = Library.albums(this, sort);
            Rows.Groups a = new Rows.Groups(this, g, R.layout.cell_album, 0);
            a.sections(sort == Library.ALBUM_NAME ? Rows.BY_TITLE : sort == Library.ALBUM_ARTIST ? Rows.BY_ARTIST : Rows.BY_NONE);
            grid.setAdapter(a);
            grid.setOnItemClickListener(open(g));
        } else {
            List<Library.Group> g = tab == 2 ? Library.artists(this, sort) : Library.folders(this, sort);
            Rows.Groups a = new Rows.Groups(this, g, R.layout.row_item, tab == 3 ? R.drawable.a_files : 0);
            a.sections(sort == Library.GROUP_NAME ? Rows.BY_TITLE : Rows.BY_NONE);
            list.setAdapter(a);
            list.setOnItemClickListener(open(g));
        }
        if (first > 0 || offset != 0) {
            if (albums) grid.setSelection(first);
            else list.setSelectionFromTop(first, offset);
        }
    }

    private AdapterView.OnItemClickListener open(final List<Library.Group> groups) {
        return new AdapterView.OnItemClickListener() {
            @Override public void onItemClick(AdapterView<?> p, View v, int pos, long id) {
                GroupActivity.open(LibraryActivity.this, groups.get(pos));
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
    public void onLibraryChanged() { show(); }

    @Override
    public void onScanProgress(int done, int total) {
        scanLine.setVisibility(total > 0 ? View.VISIBLE : View.GONE);
        if (total > 0) {
            scanLine.setMax(total);
            scanLine.setProgress(done);
            scanLine.setContentDescription(getString(R.string.lib_reading_tags, done, total));
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        Library.addListener(this);
        getContentResolver().registerContentObserver(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, true, mediaObserver);
        onScanProgress(Library.scanDone(), Library.scanTotal());
        // back on screen: catch up with whatever changed meanwhile (cheap if nothing did)
        Library.refresh(this, false);
    }

    @Override
    protected void onStop() {
        getContentResolver().unregisterContentObserver(mediaObserver);
        handler.removeCallbacks(refresh);
        Library.removeListener(this);
        super.onStop();
    }

    @Override
    protected void onResume() {
        super.onResume();
        mini.resume();
        PlaybackService.addListener(this);
        markPlaying();
        // hearts may have changed on another screen
        if (songsAdapter != null) songsAdapter.notifyDataSetChanged();
    }

    @Override
    protected void onPause() {
        mini.pause();
        PlaybackService.removeListener(this);
        super.onPause();
    }
}
