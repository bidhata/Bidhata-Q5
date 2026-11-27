package org.bidhata.player;

import android.content.Context;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AbsListView;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.ListView;
import android.widget.TextView;

/**
 * Lyrics in place of the cover. Synced lyrics follow the song (current line in the accent
 * colour, kept in the middle) and a tap on a line jumps there; plain lyrics simply scroll.
 */
public class LyricsView extends FrameLayout {

    interface OnSeek { void seek(long ms); }

    private final ListView list;
    private final TextView message, source;
    private final Adapter adapter = new Adapter();
    private Lyrics lyrics;
    private int current = -1;
    private int accent = CoverColors.AMBER;
    private final int dim, text;
    private long userScrolledAt;
    private OnSeek onSeek;
    private OnClickListener onEmptyClick;

    public LyricsView(Context c, AttributeSet a) {
        super(c, a);
        dim = c.getColor(R.color.text_dim);
        text = c.getColor(R.color.text);
        int pad = dp(8);

        list = new ListView(c);
        list.setDivider(null);
        list.setSelector(android.R.color.transparent);
        list.setVerticalScrollBarEnabled(false);
        list.setOverScrollMode(OVER_SCROLL_NEVER);
        list.setClipToPadding(false);
        list.setAdapter(adapter);
        addView(list, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        message = new TextView(c);
        message.setGravity(Gravity.CENTER);
        message.setTextColor(dim);
        message.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        message.setLineSpacing(0, 1.2f);
        message.setPadding(pad * 2, pad, pad * 2, pad);
        addView(message, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        source = new TextView(c);
        source.setTextColor(dim);
        source.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
        source.setAlpha(0.7f);
        source.setPadding(pad, pad / 2, pad, pad / 2);
        addView(source, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL));

        // an obvious way back to the cover (the player may have no Back key)
        android.widget.ImageButton close = new android.widget.ImageButton(c);
        close.setImageResource(R.drawable.ic_close);
        close.setImageTintList(android.content.res.ColorStateList.valueOf(dim));
        close.setBackgroundResource(R.drawable.round_btn);
        close.setContentDescription(c.getString(R.string.np_lyrics_hide));
        close.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) { if (onEmptyClick != null) onEmptyClick.onClick(LyricsView.this); }
        });
        addView(close, new LayoutParams(dp(48), dp(48), Gravity.TOP | Gravity.RIGHT));

        list.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override public void onItemClick(AdapterView<?> p, View v, int pos, long id) {
                if (lyrics != null && lyrics.synced() && onSeek != null) onSeek.seek(lyrics.times[pos]);
                else if (onEmptyClick != null) onEmptyClick.onClick(LyricsView.this);
            }
        });
        list.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override public void onScrollStateChanged(AbsListView v, int state) {
                // only a finger counts: our own smooth scrolls report FLING too
                if (state == SCROLL_STATE_TOUCH_SCROLL)
                    userScrolledAt = SystemClock.uptimeMillis();
            }
            @Override public void onScroll(AbsListView v, int first, int visible, int total) { }
        });
        message.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) { if (onEmptyClick != null) onEmptyClick.onClick(LyricsView.this); }
        });
        showMessage("");
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    void setOnSeek(OnSeek s) { onSeek = s; }

    /** The close button, and taps that are not on a synced line (plain lyrics, messages): back to the cover. */
    void setOnBackgroundClick(OnClickListener l) { onEmptyClick = l; }

    void setAccent(int c) {
        accent = c;
        recolour();
    }

    void showMessage(String m) {
        lyrics = null;
        current = -1;
        adapter.notifyDataSetChanged();
        list.setVisibility(GONE);
        source.setVisibility(GONE);
        message.setVisibility(VISIBLE);
        message.setText(m);
    }

    void setLyrics(Lyrics l, String from) {
        lyrics = l;
        current = -1;
        userScrolledAt = 0;
        message.setVisibility(GONE);
        list.setVisibility(VISIBLE);
        source.setVisibility(from == null ? GONE : VISIBLE);
        source.setText(from);
        adapter.notifyDataSetChanged();
        list.setSelectionFromTop(0, 0);
    }

    boolean synced() { return lyrics != null && lyrics.synced(); }

    Lyrics lyrics() { return lyrics; }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        // room above the first and below the last line, so any line can sit in the middle
        list.setPadding(0, h / 2 - dp(16), 0, h / 2);
    }

    /** Called from the screen's tick while the lyrics are showing. */
    void setPosition(long ms, boolean animate) {
        if (lyrics == null || !lyrics.synced()) return;
        int i = lyrics.lineAt(ms);
        if (i == current) return;
        current = i;
        recolour();
        // a finger moved the list recently: let the reader be
        if (i < 0 || SystemClock.uptimeMillis() - userScrolledAt < 4000) return;
        // offsets count from below the top padding, which already ends just above the middle
        if (animate) list.smoothScrollToPositionFromTop(i, 0, 400);
        else list.setSelectionFromTop(i, 0);
    }

    /** Only the rows on screen change colour; nothing is rebuilt. */
    private void recolour() {
        int first = list.getFirstVisiblePosition();
        for (int k = 0; k < list.getChildCount(); k++) paint((TextView) list.getChildAt(k), first + k);
    }

    private void paint(TextView v, int pos) {
        boolean synced = lyrics != null && lyrics.synced();
        v.setTextColor(!synced ? text : pos == current ? accent : dim);
    }

    private final class Adapter extends BaseAdapter {
        @Override public int getCount() { return lyrics == null ? 0 : lyrics.lines.length; }
        @Override public Object getItem(int i) { return lyrics.lines[i]; }
        @Override public long getItemId(int i) { return i; }
        @Override public boolean isEnabled(int i) { return lyrics != null; }

        @Override
        public View getView(int pos, View convert, ViewGroup parent) {
            TextView v = (TextView) convert;
            if (v == null) {
                v = new TextView(getContext());
                v.setGravity(Gravity.CENTER_HORIZONTAL);
                v.setLineSpacing(0, 1.15f);
                v.setPadding(dp(12), dp(7), dp(12), dp(7));
                v.setMinHeight(dp(40));
            }
            boolean synced = lyrics.synced();
            v.setTextSize(TypedValue.COMPLEX_UNIT_SP, synced ? 18 : 15);
            String s = lyrics.lines[pos];
            v.setText(s.trim().isEmpty() ? (synced ? "♪" : " ") : s);
            paint(v, pos);
            return v;
        }
    }
}
