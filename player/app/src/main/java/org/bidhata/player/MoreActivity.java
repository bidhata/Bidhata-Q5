package org.bidhata.player;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Everything beyond the library: one row per feature (Features.ENTRIES). */
public class MoreActivity extends Activity {

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        ScrollView sv = new ScrollView(this);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        sv.addView(col);
        TextView title = (TextView) LayoutInflater.from(this).inflate(R.layout.page_title, col, false);
        title.setText(R.string.more);
        col.addView(title);
        for (Object[] e : Features.ENTRIES) {
            final Class<?> target = (Class<?>) e[1];
            View row = LayoutInflater.from(this).inflate(R.layout.row_item, col, false);
            ((TextView) row.findViewById(R.id.title)).setText((Integer) e[0]);
            row.findViewById(R.id.sub).setVisibility(View.GONE);
            row.findViewById(R.id.cover).setVisibility(View.GONE);
            row.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { startActivity(new Intent(MoreActivity.this, target)); }
            });
            col.addView(row);
        }
        setContentView(sv);
    }
}
