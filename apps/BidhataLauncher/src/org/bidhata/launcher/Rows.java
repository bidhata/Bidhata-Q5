package org.bidhata.launcher;

import android.content.Context;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

/** The settings pages' building blocks, drawn in code so every page looks the same. */
final class Rows {

    private Rows() { }

    static int dp(Context c, float v) {
        return (int) (v * c.getResources().getDisplayMetrics().density + 0.5f);
    }

    /** Page title in the launcher's serif. */
    static TextView title(Context c, CharSequence text) {
        TextView t = new TextView(c);
        t.setText(text);
        t.setTextColor(c.getColor(R.color.text));
        t.setTextSize(26);
        t.setTypeface(Typeface.SERIF);
        t.setPadding(0, 0, 0, dp(c, 12));
        return t;
    }

    /** Small dim heading above a group of rows. */
    static TextView heading(Context c, CharSequence text) {
        TextView t = new TextView(c);
        t.setText(text);
        t.setTextColor(c.getColor(R.color.accent));
        t.setTextSize(13);
        t.setPadding(dp(c, 4), dp(c, 14), 0, dp(c, 6));
        return t;
    }

    /** A tappable row: label and an optional second line. */
    static LinearLayout row(Context c, CharSequence label, CharSequence sub, View.OnClickListener tap) {
        LinearLayout r = new LinearLayout(c);
        r.setOrientation(LinearLayout.VERTICAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setBackgroundResource(R.drawable.tile_bg);
        r.setMinimumHeight(dp(c, 56));
        r.setPadding(dp(c, 14), dp(c, 10), dp(c, 14), dp(c, 10));
        TextView l = new TextView(c);
        l.setText(label);
        l.setTextColor(c.getColor(R.color.text));
        l.setTextSize(15);
        r.addView(l);
        TextView s = new TextView(c);
        s.setTextColor(c.getColor(R.color.text_dim));
        s.setTextSize(12);
        s.setTag("sub");
        if (sub != null && sub.length() > 0) s.setText(sub); else s.setVisibility(View.GONE);
        r.addView(s);
        if (tap != null) r.setOnClickListener(tap);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(c, 8);
        r.setLayoutParams(lp);
        return r;
    }

    static void setSub(View row, CharSequence sub) {
        TextView s = (TextView) row.findViewWithTag("sub");
        s.setText(sub);
        s.setVisibility(sub != null && sub.length() > 0 ? View.VISIBLE : View.GONE);
    }

    /** An on/off row. */
    static Switch toggle(Context c, CharSequence label) {
        Switch s = new Switch(c);
        s.setText(label);
        s.setTextColor(c.getColor(R.color.text));
        s.setTextSize(15);
        s.setBackgroundResource(R.drawable.tile_bg);
        s.setMinHeight(dp(c, 56));
        s.setPadding(dp(c, 14), 0, dp(c, 14), 0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(c, 8);
        s.setLayoutParams(lp);
        return s;
    }

    /** A scrolling page with 16dp padding; add rows to the returned column. */
    static LinearLayout page(android.app.Activity a) {
        android.widget.ScrollView sv = new android.widget.ScrollView(a);
        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(a, 16), dp(a, 16), dp(a, 16), dp(a, 24));
        sv.addView(col);
        a.setContentView(sv);
        return col;
    }
}
