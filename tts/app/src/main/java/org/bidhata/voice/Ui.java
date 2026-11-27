package org.bidhata.voice;

import android.animation.AnimatorInflater;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * Page parts in the Bidhata look (player/design-system/MASTER.md). The Q5 may have no Back key:
 * every page has an on-screen back arrow, every dialog a Close button and closes on a tap outside.
 */
final class Ui {
    private Ui() { }

    static int dp(Context c, float v) { return (int) (v * c.getResources().getDisplayMetrics().density + 0.5f); }

    /** Sets a scrolling page with a back arrow and serif title; returns the column to fill. */
    static LinearLayout page(final Activity a, CharSequence title) {
        LinearLayout root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        root.addView(header(a, title));
        ScrollView sv = new ScrollView(a);
        sv.setFillViewport(true);
        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(a, 16), dp(a, 4), dp(a, 16), dp(a, 24));
        sv.addView(col, new ScrollView.LayoutParams(-1, -2));
        root.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1));
        a.setContentView(root);
        return col;
    }

    static View header(final Activity a, CharSequence title) {
        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(a, 4), dp(a, 8), dp(a, 16), dp(a, 4));
        ImageButton back = new ImageButton(a);
        back.setImageResource(R.drawable.ic_back);
        back.setBackgroundResource(R.drawable.round_btn);
        back.setContentDescription(a.getString(R.string.back));
        back.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { a.finish(); }
        });
        row.addView(back, new LinearLayout.LayoutParams(dp(a, 48), dp(a, 48)));
        TextView t = new TextView(a);
        t.setText(title);
        t.setTextColor(a.getColor(R.color.text));
        t.setTextSize(24);
        t.setTypeface(Typeface.SERIF);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setPadding(dp(a, 4), 0, 0, 0);
        row.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
        return row;
    }

    static TextView section(ViewGroup parent, CharSequence label) {
        Context c = parent.getContext();
        TextView t = new TextView(c);
        t.setText(label);
        t.setTextColor(c.getColor(R.color.accent));
        t.setTextSize(13);
        t.setAllCaps(true);
        t.setLetterSpacing(0.06f);
        t.setPadding(dp(c, 4), dp(c, 20), 0, dp(c, 8));
        parent.addView(t);
        return t;
    }

    static TextView note(ViewGroup parent, CharSequence text) {
        Context c = parent.getContext();
        TextView t = new TextView(c);
        t.setText(text);
        t.setTextColor(c.getColor(R.color.text_dim));
        t.setTextSize(13);
        t.setLineSpacing(0, 1.15f);
        t.setPadding(dp(c, 4), dp(c, 4), dp(c, 4), dp(c, 8));
        parent.addView(t);
        return t;
    }

    /** A tile row: title and a dim subtitle (returned, to update later). */
    static TextView row(ViewGroup parent, CharSequence title, CharSequence sub, View.OnClickListener click) {
        return row(parent, 0, title, sub, click);
    }

    static TextView row(ViewGroup parent, int icon, CharSequence title, CharSequence sub, View.OnClickListener click) {
        Context c = parent.getContext();
        LinearLayout tile = new LinearLayout(c);
        tile.setOrientation(LinearLayout.HORIZONTAL);
        tile.setGravity(Gravity.CENTER_VERTICAL);
        tile.setMinimumHeight(dp(c, 56));
        tile.setPadding(dp(c, 14), dp(c, 10), dp(c, 14), dp(c, 10));
        if (click != null) {
            tile.setBackgroundResource(R.drawable.tile_bg);
            tile.setStateListAnimator(AnimatorInflater.loadStateListAnimator(c, R.animator.press));
            tile.setOnClickListener(click);
            tile.setClickable(true);
        }
        if (icon != 0) {
            ImageView iv = new ImageView(c);
            iv.setImageResource(icon);
            LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(dp(c, 24), dp(c, 24));
            ip.rightMargin = dp(c, 14);
            tile.addView(iv, ip);
        }
        LinearLayout texts = new LinearLayout(c);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView t = new TextView(c);
        t.setText(title);
        t.setTextColor(c.getColor(R.color.text));
        t.setTextSize(15);
        texts.addView(t);
        TextView s = new TextView(c);
        s.setTextColor(c.getColor(R.color.text_dim));
        s.setTextSize(13);
        setSub(s, sub);
        texts.addView(s);
        tile.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(c, 8);
        parent.addView(tile, lp);
        return s;
    }

    static void setSub(TextView s, CharSequence sub) {
        s.setText(sub);
        s.setVisibility(sub == null || sub.length() == 0 ? View.GONE : View.VISIBLE);
    }

    /** The main action of a page: an amber pill, 48dp high. */
    static TextView button(ViewGroup parent, CharSequence label, View.OnClickListener click) {
        Context c = parent.getContext();
        TextView b = new TextView(c);
        b.setText(label);
        b.setTextColor(c.getColor(R.color.bg));
        b.setTextSize(15);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setGravity(Gravity.CENTER);
        b.setMinHeight(dp(c, 48));
        b.setPadding(dp(c, 24), 0, dp(c, 24), 0);
        b.setBackgroundResource(R.drawable.btn_accent);
        b.setOnClickListener(click);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, dp(c, 48));
        lp.topMargin = dp(c, 8);
        lp.bottomMargin = dp(c, 8);
        lp.rightMargin = dp(c, 8);
        parent.addView(b, lp);
        return b;
    }

    /** A quieter button (outline tile). */
    static TextView button2(ViewGroup parent, CharSequence label, View.OnClickListener click) {
        Context c = parent.getContext();
        TextView b = new TextView(c);
        b.setText(label);
        b.setTextColor(c.getColor(R.color.accent));
        b.setTextSize(15);
        b.setGravity(Gravity.CENTER);
        b.setMinHeight(dp(c, 48));
        b.setPadding(dp(c, 20), 0, dp(c, 20), 0);
        b.setBackgroundResource(R.drawable.tile_bg);
        b.setOnClickListener(click);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, dp(c, 48));
        lp.topMargin = dp(c, 8);
        lp.bottomMargin = dp(c, 8);
        lp.rightMargin = dp(c, 8);
        parent.addView(b, lp);
        return b;
    }

    static LinearLayout hrow(ViewGroup parent) {
        LinearLayout r = new LinearLayout(parent.getContext());
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        parent.addView(r, new LinearLayout.LayoutParams(-1, -2));
        return r;
    }

    /** Every dialog: a Close button and closes when tapped outside. */
    static AlertDialog show(AlertDialog.Builder b) {
        b.setNegativeButton(R.string.close, null);
        AlertDialog d = b.create();
        d.setCanceledOnTouchOutside(true);
        d.show();
        return d;
    }

    /** A dialog that picks something: a Cancel button, and closes when tapped outside. */
    static AlertDialog showCancel(AlertDialog.Builder b) {
        b.setNegativeButton(R.string.cancel, null);
        AlertDialog d = b.create();
        d.setCanceledOnTouchOutside(true);
        d.show();
        return d;
    }

    /** Single choice from a list; closes on pick. */
    static AlertDialog choose(Context c, CharSequence title, CharSequence[] items, int checked,
                              final DialogInterface.OnClickListener pick) {
        AlertDialog.Builder b = new AlertDialog.Builder(c).setTitle(title)
                .setSingleChoiceItems(items, checked, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        d.dismiss();
                        pick.onClick(d, which);
                    }
                });
        return show(b);
    }

    static String size(long bytes) {
        if (bytes >= 1 << 20) return String.format(java.util.Locale.US, "%.0f MB", bytes / 1048576.0);
        return String.format(java.util.Locale.US, "%d KB", Math.max(1, bytes / 1024));
    }
}
