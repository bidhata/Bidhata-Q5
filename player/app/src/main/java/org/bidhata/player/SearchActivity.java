package org.bidhata.player;

import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Live search over songs, albums and artists; results grouped, tap to play or open. */
public class SearchActivity extends Activity implements PlaybackService.Listener {

    private static final int LIMIT = 60;

    private EditText query;
    private View clear;
    private TextView empty;
    private ListView list;
    private final ResultsAdapter adapter = new ResultsAdapter();
    private MiniPlayer mini;
    private final Handler handler = new Handler();
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    /** only the newest query's results are shown */
    private volatile int generation;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.library_search);
        query = (EditText) findViewById(R.id.query);
        clear = findViewById(R.id.clear);
        empty = (TextView) findViewById(R.id.empty);
        list = (ListView) findViewById(R.id.list);
        list.setAdapter(adapter);
        mini = new MiniPlayer(this);
        findViewById(R.id.back).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { hideKeyboard(); finish(); }
        });

        query.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(Editable s) {
                clear.setVisibility(s.length() > 0 ? View.VISIBLE : View.GONE);
                handler.removeCallbacks(run);
                handler.postDelayed(run, 150); // let fast typing settle
            }
        });
        query.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override public boolean onEditorAction(TextView v, int action, KeyEvent e) {
                if (action != EditorInfo.IME_ACTION_SEARCH) return false;
                hideKeyboard();
                return true;
            }
        });
        clear.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { query.setText(""); }
        });
        list.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override public void onItemClick(AdapterView<?> p, View v, int pos, long id) {
                Object o = adapter.getItem(pos);
                if (o instanceof Track) {
                    PlaybackService s = PlaybackService.get();
                    List<Track> songs = adapter.songs;
                    if (s != null) s.playTapped(songs, songs.indexOf(o));
                } else if (o instanceof Library.Group) {
                    GroupActivity.open(SearchActivity.this, (Library.Group) o);
                }
            }
        });
        list.setOnItemLongClickListener(new AdapterView.OnItemLongClickListener() {
            @Override public boolean onItemLongClick(AdapterView<?> p, View v, int pos, long id) {
                Object o = adapter.getItem(pos);
                if (!(o instanceof Track)) return false;
                SongMenu.show(SearchActivity.this, (Track) o, new Runnable() {
                    @Override public void run() { adapter.notifyDataSetChanged(); }
                });
                return true;
            }
        });
        list.setOnScrollListener(new android.widget.AbsListView.OnScrollListener() {
            @Override public void onScrollStateChanged(android.widget.AbsListView v, int state) {
                if (state != SCROLL_STATE_IDLE) hideKeyboard(); // more room for results
            }
            @Override public void onScroll(android.widget.AbsListView v, int a, int b, int c) { }
        });
    }

    private final Runnable run = new Runnable() {
        @Override public void run() {
            final String q = query.getText().toString();
            final int gen = ++generation;
            if (q.trim().isEmpty()) {
                adapter.set(new Library.Results());
                empty.setText(R.string.lib_search_start);
                empty.setVisibility(View.VISIBLE);
                return;
            }
            worker.execute(new Runnable() {
                @Override public void run() {
                    if (gen != generation) return;
                    Library.load(getApplicationContext());
                    final Library.Results r = Library.search(getApplicationContext(), q, LIMIT);
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            if (gen != generation || isFinishing()) return;
                            adapter.set(r);
                            list.setSelection(0);
                            boolean none = adapter.getCount() == 0;
                            empty.setText(getString(R.string.lib_search_nothing, q.trim()));
                            empty.setVisibility(none ? View.VISIBLE : View.GONE);
                        }
                    });
                }
            });
        }
    };

    private void hideKeyboard() {
        InputMethodManager im = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (im != null) im.hideSoftInputFromWindow(query.getWindowToken(), 0);
    }

    @Override
    public void onPlayerChanged() {
        PlaybackService s = PlaybackService.get();
        Track t = s != null ? s.current() : null;
        long id = t != null ? t.id : -1;
        if (adapter.playingId != id) {
            adapter.playingId = id;
            adapter.notifyDataSetChanged();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        mini.resume();
        PlaybackService.addListener(this);
        onPlayerChanged();
    }

    @Override
    protected void onPause() {
        mini.pause();
        PlaybackService.removeListener(this);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacks(run);
        worker.shutdownNow();
        super.onDestroy();
    }

    /** Headings, songs, albums and artists in one recycled list. */
    private final class ResultsAdapter extends BaseAdapter {
        private final List<Object> rows = new ArrayList<>();
        List<Track> songs = new ArrayList<>();
        long playingId = -1;

        void set(Library.Results r) {
            rows.clear();
            songs = r.songs;
            section(R.string.lib_songs, r.songs);
            section(R.string.lib_albums, r.albums);
            section(R.string.lib_artists, r.artists);
            notifyDataSetChanged();
        }

        private void section(int title, List<?> items) {
            if (items.isEmpty()) return;
            rows.add(getString(title));
            rows.addAll(items);
        }

        @Override public int getCount() { return rows.size(); }
        @Override public Object getItem(int i) { return rows.get(i); }
        @Override public long getItemId(int i) { return i; }
        @Override public int getViewTypeCount() { return 3; }
        @Override public boolean isEnabled(int i) { return !(rows.get(i) instanceof String); }

        @Override
        public int getItemViewType(int i) {
            Object o = rows.get(i);
            return o instanceof String ? 0 : o instanceof Track ? 1 : 2;
        }

        @Override
        public View getView(int i, View convert, ViewGroup parent) {
            Object o = rows.get(i);
            if (o instanceof String) {
                TextView v = (TextView) (convert != null ? convert
                        : LayoutInflater.from(SearchActivity.this).inflate(R.layout.library_section, parent, false));
                v.setText((String) o);
                return v;
            }
            if (o instanceof Track) {
                Track t = (Track) o;
                View v = Rows.recycle(SearchActivity.this, convert, parent, R.layout.library_row_song);
                Rows.Holder h = (Rows.Holder) v.getTag();
                h.title.setText(t.title);
                h.title.setTextColor(getColor(t.id == playingId ? R.color.accent : R.color.text));
                h.sub.setText(t.subtitle());
                h.fav.setVisibility(Library.isFavourite(t) ? View.VISIBLE : View.GONE);
                Art.into(SearchActivity.this, h.cover, t, 128, R.drawable.a_music);
                return v;
            }
            Library.Group g = (Library.Group) o;
            View v = Rows.recycle(SearchActivity.this, convert, parent, R.layout.row_item);
            Rows.Holder h = (Rows.Holder) v.getTag();
            h.title.setText(g.name);
            String n = Rows.count(SearchActivity.this, g.tracks.size());
            h.sub.setText(g.sub != null && !g.sub.isEmpty() ? g.sub + " · " + n : n);
            if (g.tracks.isEmpty()) {
                h.cover.setTag(null);
                h.cover.setScaleType(ImageView.ScaleType.CENTER);
                h.cover.setImageResource(R.drawable.a_music);
            } else {
                Art.into(SearchActivity.this, h.cover, g.tracks.get(0), 128, R.drawable.a_music);
            }
            return v;
        }
    }
}
