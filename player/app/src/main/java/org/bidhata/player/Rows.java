package org.bidhata.player;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.SectionIndexer;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** List adapters for songs and for groups (albums, artists, folders). Rows are recycled. */
final class Rows {

    private Rows() { }

    static final class Holder {
        final ImageView cover;
        final TextView title, sub;
        final ImageView fav;
        Holder(View v) {
            cover = (ImageView) v.findViewById(R.id.cover);
            title = (TextView) v.findViewById(R.id.title);
            sub = (TextView) v.findViewById(R.id.sub);
            fav = (ImageView) v.findViewById(R.id.fav);
        }
    }

    static View recycle(Context c, View convert, ViewGroup parent, int layout) {
        if (convert != null) return convert;
        View v = LayoutInflater.from(c).inflate(layout, parent, false);
        v.setTag(new Holder(v));
        return v;
    }

    /** Back arrow and title for a secondary screen (the Q5 may have no Back key). */
    static View topBar(final android.app.Activity a, ViewGroup parent, CharSequence title) {
        View bar = LayoutInflater.from(a).inflate(R.layout.library_top_bar, parent, false);
        ((TextView) bar.findViewById(R.id.bar_title)).setText(title);
        bar.findViewById(R.id.back).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { a.finish(); }
        });
        return bar;
    }

    static String count(Context c, int n) {
        return n == 1 ? c.getString(R.string.one_song) : c.getString(R.string.songs_count, n);
    }

    /** What the fast-scroll letters follow. */
    static final int BY_NONE = 0, BY_TITLE = 1, BY_ARTIST = 2, BY_ALBUM = 3;

    /** A–Z letters for the fast-scroll thumb, made from the list as sorted. */
    static final class Index {
        String[] labels = new String[0];
        int[] starts = new int[0];

        void build(List<String> keys) {
            List<String> l = new ArrayList<>();
            List<Integer> s = new ArrayList<>();
            String prev = null;
            for (int i = 0; i < keys.size(); i++) {
                String k = Library.letter(keys.get(i));
                if (!k.equals(prev)) {
                    l.add(k);
                    s.add(i);
                    prev = k;
                }
            }
            labels = l.toArray(new String[0]);
            starts = new int[s.size()];
            for (int i = 0; i < starts.length; i++) starts[i] = s.get(i);
        }

        void clear() {
            labels = new String[0];
            starts = new int[0];
        }

        int position(int section) {
            if (starts.length == 0) return 0;
            return starts[Math.max(0, Math.min(section, starts.length - 1))];
        }

        int section(int position) {
            int i = Arrays.binarySearch(starts, position);
            return Math.max(0, i >= 0 ? i : -i - 2);
        }
    }

    /** Songs; the one playing now is shown in amber, favourites carry a small heart. */
    static class Songs extends BaseAdapter implements SectionIndexer {
        private final Context c;
        private List<Track> items;
        private final Index index = new Index();
        long playingId = -1;

        Songs(Context c, List<Track> items) { this.c = c; this.items = items; }

        /** New contents without resetting the scroll position. */
        void setItems(List<Track> items, int sectionsBy) {
            this.items = items;
            sections(sectionsBy);
            notifyDataSetChanged();
        }

        void sections(int by) {
            if (by == BY_NONE) {
                index.clear();
                return;
            }
            List<String> keys = new ArrayList<>(items.size());
            for (Track t : items) keys.add(by == BY_ARTIST ? t.artist : by == BY_ALBUM ? t.album : t.title);
            index.build(keys);
        }

        List<Track> items() { return items; }

        @Override public int getCount() { return items.size(); }
        @Override public Track getItem(int i) { return items.get(i); }
        @Override public long getItemId(int i) { return items.get(i).id; }

        @Override
        public View getView(int i, View convert, ViewGroup parent) {
            View v = recycle(c, convert, parent, R.layout.library_row_song);
            Holder h = (Holder) v.getTag();
            Track t = items.get(i);
            h.title.setText(t.title);
            h.title.setTextColor(c.getColor(t.id == playingId ? R.color.accent : R.color.text));
            h.sub.setText(t.subtitle());
            h.fav.setVisibility(Library.isFavourite(t) ? View.VISIBLE : View.GONE);
            Art.into(c, h.cover, t, 128, R.drawable.a_music);
            return v;
        }

        @Override public Object[] getSections() { return index.labels; }
        @Override public int getPositionForSection(int s) { return index.position(s); }
        @Override public int getSectionForPosition(int p) { return index.section(p); }
    }

    /** Albums (grid cells), artists and folders (rows). */
    static class Groups extends BaseAdapter implements SectionIndexer {
        private final Context c;
        private List<Library.Group> items;
        private final int layout;
        private final int icon;
        private final Index index = new Index();

        /** icon: placeholder for rows without a cover; 0 = use the first song's cover */
        Groups(Context c, List<Library.Group> items, int layout, int icon) {
            this.c = c; this.items = items; this.layout = layout; this.icon = icon;
        }

        void setItems(List<Library.Group> items, int sectionsBy) {
            this.items = items;
            sections(sectionsBy);
            notifyDataSetChanged();
        }

        void sections(int by) {
            if (by == BY_NONE) {
                index.clear();
                return;
            }
            List<String> keys = new ArrayList<>(items.size());
            for (Library.Group g : items) keys.add(g.last ? "…" : by == BY_ARTIST ? g.artist : g.name);
            index.build(keys);
        }

        List<Library.Group> items() { return items; }

        @Override public int getCount() { return items.size(); }
        @Override public Library.Group getItem(int i) { return items.get(i); }
        @Override public long getItemId(int i) { return i; }

        @Override
        public View getView(int i, View convert, ViewGroup parent) {
            View v = recycle(c, convert, parent, layout);
            Holder h = (Holder) v.getTag();
            Library.Group g = items.get(i);
            h.title.setText(g.name);
            String n = count(c, g.tracks.size());
            boolean cell = layout == R.layout.cell_album;
            if (cell) h.sub.setText(g.sub != null && !g.sub.isEmpty() ? g.sub : n);
            else h.sub.setText(g.sub != null && !g.sub.isEmpty() && !g.sub.startsWith("/") ? g.sub + " · " + n : n);
            if (icon == 0 && !g.tracks.isEmpty()) {
                Art.into(c, h.cover, g.tracks.get(0), cell ? 320 : 128, R.drawable.a_music);
            } else {
                h.cover.setTag(null);
                h.cover.setScaleType(ImageView.ScaleType.CENTER);
                h.cover.setImageResource(icon != 0 ? icon : R.drawable.a_music);
            }
            return v;
        }

        @Override public Object[] getSections() { return index.labels; }
        @Override public int getPositionForSection(int s) { return index.position(s); }
        @Override public int getSectionForPosition(int p) { return index.section(p); }
    }
}
