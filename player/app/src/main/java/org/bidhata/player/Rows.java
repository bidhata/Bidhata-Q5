package org.bidhata.player;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.TextView;

import java.util.List;

/** List adapters for songs and for groups (albums, artists, folders). Rows are recycled. */
final class Rows {

    private Rows() { }

    static final class Holder {
        final ImageView cover;
        final TextView title, sub;
        Holder(View v) {
            cover = (ImageView) v.findViewById(R.id.cover);
            title = (TextView) v.findViewById(R.id.title);
            sub = (TextView) v.findViewById(R.id.sub);
        }
    }

    static View recycle(Context c, View convert, ViewGroup parent, int layout) {
        if (convert != null) return convert;
        View v = LayoutInflater.from(c).inflate(layout, parent, false);
        v.setTag(new Holder(v));
        return v;
    }

    static String count(Context c, int n) {
        return n == 1 ? c.getString(R.string.one_song) : c.getString(R.string.songs_count, n);
    }

    /** Songs; the one playing now is shown in amber. */
    static class Songs extends BaseAdapter {
        private final Context c;
        private final List<Track> items;
        long playingId = -1;

        Songs(Context c, List<Track> items) { this.c = c; this.items = items; }

        @Override public int getCount() { return items.size(); }
        @Override public Track getItem(int i) { return items.get(i); }
        @Override public long getItemId(int i) { return items.get(i).id; }

        @Override
        public View getView(int i, View convert, ViewGroup parent) {
            View v = recycle(c, convert, parent, R.layout.row_item);
            Holder h = (Holder) v.getTag();
            Track t = items.get(i);
            h.title.setText(t.title);
            h.title.setTextColor(c.getColor(t.id == playingId ? R.color.accent : R.color.text));
            h.sub.setText(t.subtitle());
            Art.into(c, h.cover, t.albumId, 128, R.drawable.a_music);
            return v;
        }
    }

    /** Albums (grid cells), artists and folders (rows). */
    static class Groups extends BaseAdapter {
        private final Context c;
        private final List<Library.Group> items;
        private final int layout;
        private final int icon;

        /** icon: placeholder for rows without a cover; 0 = use the first song's album cover */
        Groups(Context c, List<Library.Group> items, int layout, int icon) {
            this.c = c; this.items = items; this.layout = layout; this.icon = icon;
        }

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
            h.sub.setText(g.sub != null && !g.sub.isEmpty() && layout == R.layout.cell_album ? g.sub : n);
            if (icon == 0) {
                Art.into(c, h.cover, g.tracks.get(0).albumId, layout == R.layout.cell_album ? 320 : 128, R.drawable.a_music);
            } else {
                h.cover.setTag(null);
                h.cover.setScaleType(ImageView.ScaleType.CENTER);
                h.cover.setImageResource(icon);
            }
            return v;
        }
    }
}
