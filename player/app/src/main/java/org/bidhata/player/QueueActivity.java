package org.bidhata.player;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.TextView;

import java.util.Collections;
import java.util.List;

/**
 * The play queue: what plays now and next, repeat / shuffle / stop-after, and editing (tap to
 * jump, long-press for a menu, "Edit order" for up / down / remove on every row).
 */
public class QueueActivity extends Activity implements PlaybackService.Listener {

    private ListView list;
    private TextView empty;
    private ImageButton editButton;
    private View repeatCell, shuffleCell, stopCell;
    private final Adapter adapter = new Adapter();
    private boolean editing;
    private boolean scrolled;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.queue_screen);
        PlaybackService.start(this);
        QueueUi.header(this, getString(R.string.queue_title));
        QueueUi.action(this, R.drawable.queue_ic_clear, R.string.queue_clear_upcoming, v -> confirmClear());
        editButton = QueueUi.action(this, R.drawable.queue_ic_edit, R.string.queue_edit, v -> {
            editing = !editing;
            editButton.setImageResource(editing ? R.drawable.queue_ic_check : R.drawable.queue_ic_edit);
            editButton.setContentDescription(getString(editing ? R.string.queue_done : R.string.queue_edit));
            QueueUi.tint(editButton, editing);
            adapter.notifyDataSetChanged();
        });
        list = (ListView) findViewById(R.id.list);
        empty = (TextView) findViewById(R.id.empty);
        empty.setText(R.string.queue_empty);
        list.setAdapter(adapter);
        list.setOnItemClickListener((p, v, pos, id) -> {
            PlaybackService s = svc();
            if (s != null && !editing) s.jumpTo(pos);
        });
        list.setOnItemLongClickListener((p, v, pos, id) -> {
            menu(pos);
            return true;
        });
        repeatCell = findViewById(R.id.mode_repeat);
        shuffleCell = findViewById(R.id.mode_shuffle);
        stopCell = findViewById(R.id.mode_stop);
        repeatCell.setOnClickListener(v -> { if (svc() != null) svc().cycleRepeat(); });
        shuffleCell.setOnClickListener(v -> {
            PlaybackService s = svc();
            if (s != null) s.setShuffleMode((s.shuffleMode() + 1) % 3);
        });
        stopCell.setOnClickListener(v -> {
            PlaybackService s = svc();
            if (s != null) s.setStopAfterCurrent(!s.stopsAfterCurrent());
        });
    }

    private PlaybackService svc() { return PlaybackService.get(); }

    private List<Track> items() {
        PlaybackService s = svc();
        return s != null ? s.queue() : Collections.<Track>emptyList();
    }

    @Override
    public void onPlayerChanged() {
        PlaybackService s = svc();
        List<Track> q = items();
        empty.setVisibility(q.isEmpty() ? View.VISIBLE : View.GONE);
        adapter.notifyDataSetChanged();
        if (s == null) return;
        int idx = s.index();
        String count = Rows.count(this, q.size());
        long left = QueueUi.totalMs(q, idx) - (idx >= 0 ? s.positionMs() : 0);
        QueueUi.sub(this, q.isEmpty() ? "" : getString(R.string.queue_left, count, NowPlayingActivity.time(left)));
        if (!scrolled && !q.isEmpty()) {
            scrolled = true;
            list.setSelection(Math.max(0, idx - 1));
        }
        int r = s.repeatMode();
        mode(repeatCell, r == PlaybackService.REPEAT_ONE ? R.drawable.ic_repeat_one : R.drawable.ic_repeat,
                r == PlaybackService.REPEAT_OFF ? R.string.queue_repeat_short_off
                        : r == PlaybackService.REPEAT_ALL ? R.string.queue_repeat_short_all : R.string.queue_repeat_short_one,
                r != PlaybackService.REPEAT_OFF,
                r == PlaybackService.REPEAT_OFF ? R.string.repeat_off
                        : r == PlaybackService.REPEAT_ALL ? R.string.repeat_all : R.string.repeat_one);
        int sh = s.shuffleMode();
        mode(shuffleCell, R.drawable.ic_shuffle,
                sh == PlaybackService.SHUFFLE_ALBUMS ? R.string.queue_shuffle_albums_short : R.string.shuffle,
                sh != PlaybackService.SHUFFLE_OFF,
                sh == PlaybackService.SHUFFLE_OFF ? R.string.queue_shuffle_off
                        : sh == PlaybackService.SHUFFLE_SONGS ? R.string.queue_shuffle_songs : R.string.queue_shuffle_albums);
        mode(stopCell, R.drawable.queue_ic_stop_after, R.string.queue_stop_after_short, s.stopsAfterCurrent(),
                R.string.queue_stop_after);
    }

    private void mode(View cell, int icon, int label, boolean on, int description) {
        int color = getColor(on ? R.color.accent : R.color.text_dim);
        ImageView i = (ImageView) cell.findViewById(R.id.mode_icon);
        i.setImageResource(icon);
        i.setImageTintList(ColorStateList.valueOf(color));
        TextView t = (TextView) cell.findViewById(R.id.mode_label);
        t.setText(label);
        t.setTextColor(color);
        cell.setContentDescription(getString(description));
        cell.setSelected(on);
    }

    private void confirmClear() {
        PlaybackService s = svc();
        if (s == null || s.index() + 1 >= s.queue().size()) return;
        QueueMenu.show(QueueMenu.dialog(this).setMessage(R.string.queue_clear_upcoming_q)
                .setPositiveButton(R.string.queue_clear_upcoming, (d, w) -> { if (svc() != null) svc().clearUpcoming(); })
                .setNegativeButton(R.string.queue_cancel, null));
    }

    private void menu(final int pos) {
        final PlaybackService s = svc();
        if (s == null || pos >= s.queue().size()) return;
        final Track t = s.queue().get(pos);
        String[] items = {
            getString(R.string.queue_play_next), getString(R.string.queue_move_up), getString(R.string.queue_move_down),
            getString(R.string.queue_add_to_playlist), getString(R.string.queue_remove),
        };
        QueueMenu.show(QueueMenu.dialog(this).setTitle(t.title).setItems(items, (d, which) -> {
            PlaybackService sv = svc();
            if (sv == null || pos >= sv.queue().size() || sv.queue().get(pos) != t) return;
            int cur = sv.index();
            if (which == 0) {
                if (pos != cur) sv.move(pos, pos < cur ? cur : cur + 1);
            } else if (which == 1) {
                sv.move(pos, pos - 1);
            } else if (which == 2) {
                sv.move(pos, pos + 1);
            } else if (which == 3) {
                QueueMenu.addToPlaylist(this, Collections.singletonList(t));
            } else {
                sv.remove(pos);
            }
        }).setNegativeButton(R.string.queue_close, null));
    }

    @Override
    protected void onResume() {
        super.onResume();
        PlaybackService.addListener(this);
        onPlayerChanged();
    }

    @Override
    protected void onPause() {
        PlaybackService.removeListener(this);
        super.onPause();
    }

    private final class Adapter extends BaseAdapter {
        @Override public int getCount() { return items().size(); }
        @Override public Track getItem(int i) { return items().get(i); }
        @Override public long getItemId(int i) { return i; }

        @Override
        public View getView(final int i, View convert, ViewGroup parent) {
            View v = Rows.recycle(QueueActivity.this, convert, parent, R.layout.queue_row);
            Rows.Holder h = (Rows.Holder) v.getTag();
            PlaybackService s = svc();
            Track t = items().get(i);
            int cur = s != null ? s.index() : -1;
            h.title.setText(t.title);
            h.title.setTextColor(getColor(i == cur ? R.color.accent : i < cur ? R.color.text_dim : R.color.text));
            h.sub.setText(t.subtitle());
            h.cover.setVisibility(editing ? View.GONE : View.VISIBLE);
            if (!editing) Art.into(QueueActivity.this, h.cover, t.albumId, 128, R.drawable.a_music);
            View box = v.findViewById(R.id.edit_box);
            box.setVisibility(editing ? View.VISIBLE : View.GONE);
            v.setPadding(v.getPaddingLeft(), 0, editing ? dp(4) : dp(16), 0);
            if (editing) {
                View up = v.findViewById(R.id.up), down = v.findViewById(R.id.down);
                up.setEnabled(i > 0);
                up.setAlpha(i > 0 ? 1f : 0.3f);
                down.setEnabled(i + 1 < getCount());
                down.setAlpha(i + 1 < getCount() ? 1f : 0.3f);
                up.setOnClickListener(x -> { if (svc() != null) svc().move(i, i - 1); });
                down.setOnClickListener(x -> { if (svc() != null) svc().move(i, i + 1); });
                v.findViewById(R.id.remove).setOnClickListener(x -> { if (svc() != null) svc().remove(i); });
            }
            return v;
        }
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
}
