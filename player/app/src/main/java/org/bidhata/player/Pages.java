package org.bidhata.player;

import android.app.Activity;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Shared page parts. The Q5 may have no Back key, so every secondary page gets an on-screen one. */
final class Pages {
    private Pages() { }

    /** Back arrow + serif title, for the top of a secondary screen. */
    static View header(final Activity a, CharSequence title) {
        float dp = a.getResources().getDisplayMetrics().density;
        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding((int) (4 * dp), (int) (8 * dp), (int) (16 * dp), (int) (4 * dp));
        ImageButton back = new ImageButton(a);
        back.setImageResource(R.drawable.ic_back);
        back.setBackgroundResource(R.drawable.round_btn);
        back.setContentDescription(a.getString(R.string.back));
        back.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { a.finish(); }
        });
        row.addView(back, new LinearLayout.LayoutParams((int) (48 * dp), (int) (48 * dp)));
        TextView t = new TextView(a);
        t.setText(title);
        t.setTextColor(a.getColor(R.color.text));
        t.setTextSize(24);
        t.setTypeface(android.graphics.Typeface.SERIF);
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        t.setPadding((int) (4 * dp), 0, 0, 0);
        row.addView(t, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        return row;
    }
}
