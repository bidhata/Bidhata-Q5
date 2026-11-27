package org.bidhata.player;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** The Tools screen: tag editor, cover art, ReplayGain scanner and scrobbling. */
public class ToolsActivity extends Activity {

    private TextView scrobbleSub, gainSub;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        ScrollView sv = new ScrollView(this);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(0, 0, 0, Math.round(16 * getResources().getDisplayMetrics().density));
        sv.addView(col);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        View head = LayoutInflater.from(this).inflate(R.layout.tools_header, root, false);
        ((TextView) head.findViewById(R.id.page_title)).setText(R.string.tools);
        root.addView(head);
        root.addView(sv, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        Tools.back(this, head);

        row(col, R.drawable.tools_ic_tag, R.string.tools_tag_editor, R.string.tools_tag_editor_sub,
                ToolsPickActivity.intent(this, ToolsPickActivity.PURPOSE_TAGS,
                        ToolsPickActivity.SONGS | ToolsPickActivity.ALBUMS | ToolsPickActivity.FOLDERS));
        row(col, R.drawable.tools_ic_image, R.string.tools_cover_art, R.string.tools_cover_art_sub,
                ToolsPickActivity.intent(this, ToolsPickActivity.PURPOSE_COVER,
                        ToolsPickActivity.ALBUMS | ToolsPickActivity.FOLDERS | ToolsPickActivity.SONGS));
        gainSub = row(col, R.drawable.tools_ic_gain, R.string.tools_rg_scan, R.string.tools_rg_scan_sub,
                new Intent(this, ReplayGainScanActivity.class));
        scrobbleSub = row(col, R.drawable.tools_ic_scrobble, R.string.tools_scrobbling, R.string.tools_scrobbling_sub,
                new Intent(this, ScrobbleSettingsActivity.class));
        setContentView(root);
    }

    @Override
    protected void onResume() {
        super.onResume();
        // a line of live state under two of the tools
        gainSub.setText(ReplayGainScanService.running() ? getString(R.string.tools_rg_running)
                : getString(R.string.tools_rg_scan_sub));
        String s = Scrobbler.summary(this);
        scrobbleSub.setText(s != null ? s : getString(R.string.tools_scrobbling_sub));
    }

    private TextView row(LinearLayout col, int icon, int name, int sub, final Intent target) {
        View row = LayoutInflater.from(this).inflate(R.layout.tools_row, col, false);
        ((ImageView) row.findViewById(R.id.icon)).setImageResource(icon);
        ((TextView) row.findViewById(R.id.title)).setText(name);
        TextView s = (TextView) row.findViewById(R.id.sub);
        s.setText(sub);
        row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { startActivity(target); }
        });
        col.addView(row);
        return s;
    }
}
