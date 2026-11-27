package org.bidhata.player;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.AdapterView;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * A searchable list of songs, albums or folders, for the tools to work on.
 * PURPOSE_TAGS opens the tag editor, PURPOSE_COVER the cover screen; PURPOSE_RESULT hands the
 * choice back (kind + key, see resolve()).
 */
public class ToolsPickActivity extends Activity {

    static final String EXTRA_PURPOSE = "purpose", EXTRA_KINDS = "kinds";
    static final String EXTRA_KIND = "kind", EXTRA_KEY = "key", EXTRA_NAME = "name";
    static final int PURPOSE_TAGS = 0, PURPOSE_COVER = 1, PURPOSE_RESULT = 2;
    static final int SONGS = 1, ALBUMS = 2, FOLDERS = 4;

    private int purpose, kinds, kind;
    private EditText search;
    private ListView list;
    private TextView empty;
    private LinearLayout tabs;
    private final List<Object> shown = new ArrayList<>();

    static Intent intent(Context c, int purpose, int kinds) {
        return new Intent(c, ToolsPickActivity.class).putExtra(EXTRA_PURPOSE, purpose).putExtra(EXTRA_KINDS, kinds);
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        purpose = getIntent().getIntExtra(EXTRA_PURPOSE, PURPOSE_RESULT);
        kinds = getIntent().getIntExtra(EXTRA_KINDS, SONGS);
        setContentView(R.layout.tools_picker);
        Tools.back(this);
        ((TextView) findViewById(R.id.page_title)).setText(purpose == PURPOSE_TAGS ? R.string.tools_tag_editor
                : purpose == PURPOSE_COVER ? R.string.tools_cover_art : R.string.tools_choose);
        search = (EditText) findViewById(R.id.search);
        list = (ListView) findViewById(R.id.list);
        empty = (TextView) findViewById(R.id.empty);
        tabs = (LinearLayout) findViewById(R.id.tabs);

        int[] all = { SONGS, ALBUMS, FOLDERS };
        int[] names = { R.string.tab_songs, R.string.tab_albums, R.string.tab_folders };
        for (int i = 0; i < all.length; i++) {
            if ((kinds & all[i]) == 0) continue;
            if (kind == 0) kind = all[i];
            final int k = all[i];
            TextView t = new TextView(this);
            t.setText(names[i]);
            t.setTextSize(14);
            t.setGravity(Gravity.CENTER);
            t.setPadding(dp(14), 0, dp(14), 0);
            t.setBackgroundResource(R.drawable.round_btn);
            t.setTag(k);
            t.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { kind = k; refresh(); }
            });
            tabs.addView(t, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.MATCH_PARENT));
        }
        if (tabs.getChildCount() < 2) tabs.setVisibility(View.GONE);

        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int c, int d) { }
            @Override public void onTextChanged(CharSequence s, int a, int c, int d) { }
            @Override public void afterTextChanged(Editable s) { refresh(); }
        });
        list.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override public void onItemClick(AdapterView<?> p, View v, int pos, long id) { picked(shown.get(pos)); }
        });

        if (Library.songs().isEmpty()) {
            empty.setText(R.string.loading);
            empty.setVisibility(View.VISIBLE);
            final Context app = getApplicationContext();
            new Thread(new Runnable() {
                @Override public void run() {
                    Library.load(app);
                    runOnUiThread(new Runnable() {
                        @Override public void run() { if (!isFinishing()) refresh(); }
                    });
                }
            }, "tools-library").start();
        } else {
            refresh();
        }
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private void refresh() {
        for (int i = 0; i < tabs.getChildCount(); i++) {
            TextView t = (TextView) tabs.getChildAt(i);
            boolean on = (Integer) t.getTag() == kind;
            t.setTextColor(getColor(on ? R.color.accent : R.color.text_dim));
            t.setTypeface(null, on ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
        }
        String q = search.getText().toString().trim().toLowerCase(Locale.ROOT);
        shown.clear();
        if (kind == SONGS) {
            List<Track> songs = new ArrayList<>();
            for (Track t : Library.songs()) {
                if (q.isEmpty() || matches(q, t.title, t.artist, t.album, t.path)) songs.add(t);
            }
            shown.addAll(songs);
            list.setAdapter(new Rows.Songs(this, songs));
        } else {
            List<Library.Group> groups = new ArrayList<>();
            for (Library.Group g : kind == ALBUMS ? Library.albums(this, Library.ALBUM_NAME) : Library.folders(this, Library.GROUP_NAME)) {
                if (q.isEmpty() || matches(q, g.name, g.sub)) groups.add(g);
            }
            shown.addAll(groups);
            list.setAdapter(new Rows.Groups(this, groups, R.layout.row_item, kind == ALBUMS ? 0 : R.drawable.a_files));
        }
        boolean none = shown.isEmpty();
        empty.setText(Library.songs().isEmpty() ? R.string.empty : R.string.tools_no_match);
        empty.setVisibility(none ? View.VISIBLE : View.GONE);
    }

    private static boolean matches(String q, String... fields) {
        for (String f : fields) if (f != null && f.toLowerCase(Locale.ROOT).contains(q)) return true;
        return false;
    }

    private void picked(Object o) {
        List<Track> tracks;
        String key, name;
        if (o instanceof Track) {
            Track t = (Track) o;
            tracks = new ArrayList<>();
            tracks.add(t);
            key = t.path;
            name = t.title;
        } else {
            Library.Group g = (Library.Group) o;
            tracks = g.tracks;
            key = kind == ALBUMS ? String.valueOf(g.tracks.get(0).albumId) : g.tracks.get(0).folder();
            name = g.name;
        }
        if (purpose == PURPOSE_TAGS) {
            Tools.editTags(this, tracks);
        } else if (purpose == PURPOSE_COVER) {
            Tools.coverArt(this, tracks.get(0));
        } else {
            setResult(RESULT_OK, new Intent().putExtra(EXTRA_KIND, kind).putExtra(EXTRA_KEY, key).putExtra(EXTRA_NAME, name));
            finish();
        }
    }

    /** The songs a picked (kind, key) stands for: a song path, an album id or a folder path. */
    static List<Track> resolve(int kind, String key) {
        List<Track> out = new ArrayList<>();
        for (Track t : Library.songs()) {
            if (kind == SONGS ? t.path.equals(key)
                    : kind == ALBUMS ? String.valueOf(t.albumId).equals(key)
                    : t.folder().equals(key)) out.add(t);
        }
        return out;
    }
}
