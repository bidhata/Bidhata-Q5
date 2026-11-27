package org.bidhata.player;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.view.View;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;

/** Bits the queue screens share: the header with its back arrow, header buttons, durations. */
final class QueueUi {
    private QueueUi() { }

    /** Wires the back arrow (the player may have no Back key) and sets the title. */
    static void header(final Activity a, CharSequence title) {
        ((TextView) a.findViewById(R.id.page_title)).setText(title);
        a.findViewById(R.id.back).setOnClickListener(v -> a.finish());
    }

    static void sub(Activity a, CharSequence text) {
        TextView t = (TextView) a.findViewById(R.id.page_sub);
        t.setText(text);
        t.setVisibility(text == null || text.length() == 0 ? View.GONE : View.VISIBLE);
    }

    /** A 48dp icon button at the right of the header. */
    static ImageButton action(Activity a, int icon, int description, View.OnClickListener click) {
        ImageButton b = new ImageButton(a);
        b.setBackgroundResource(R.drawable.round_btn);
        b.setImageResource(icon);
        b.setContentDescription(a.getString(description));
        b.setOnClickListener(click);
        int px = Math.round(48 * a.getResources().getDisplayMetrics().density);
        ((LinearLayout) a.findViewById(R.id.page_actions)).addView(b, new LinearLayout.LayoutParams(px, px));
        return b;
    }

    static void tint(ImageButton b, boolean on) {
        b.setImageTintList(ColorStateList.valueOf(b.getContext().getColor(on ? R.color.accent : R.color.text)));
    }

    static long totalMs(List<Track> tracks, int from) {
        long ms = 0;
        for (int i = Math.max(0, from); i < tracks.size(); i++) ms += Math.max(0, tracks.get(i).durationMs);
        return ms;
    }
}
