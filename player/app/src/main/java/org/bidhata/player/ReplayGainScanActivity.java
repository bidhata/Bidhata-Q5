package org.bidhata.player;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.CheckBox;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Starts and follows the ReplayGain scan, and shows what it measured per file. */
public class ReplayGainScanActivity extends Activity implements ReplayGainScanService.Listener {

    private static final int PICK = 1;

    private RadioButton all, album, folder;
    private CheckBox rescan;
    private TextView start, cancel, progressText, summary, summaryLabel;
    private View progressBox;
    private ProgressBar progress;
    private final Results adapter = new Results();
    /** the chosen album or folder */
    private int pickedKind;
    private String pickedKey, pickedName;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        ListView list = new ListView(this);
        list.setDivider(null);
        list.setClipToPadding(false);
        list.setPadding(0, 0, 0, Math.round(16 * getResources().getDisplayMetrics().density));
        View head = LayoutInflater.from(this).inflate(R.layout.tools_rg, list, false);
        list.addHeaderView(head, null, false);
        list.setAdapter(adapter);
        android.widget.LinearLayout root = new android.widget.LinearLayout(this);
        root.setOrientation(android.widget.LinearLayout.VERTICAL);
        View top = LayoutInflater.from(this).inflate(R.layout.tools_header, root, false);
        root.addView(top);
        root.addView(list, new android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(root);
        Tools.back(this, top);

        ((TextView) top.findViewById(R.id.page_title)).setText(R.string.tools_rg_scan);
        rescan = (CheckBox) head.findViewById(R.id.rescan);
        start = (TextView) head.findViewById(R.id.start);
        cancel = (TextView) head.findViewById(R.id.cancel);
        progressBox = head.findViewById(R.id.progress_box);
        progress = (ProgressBar) head.findViewById(R.id.progress);
        progressText = (TextView) head.findViewById(R.id.progress_text);
        summary = (TextView) head.findViewById(R.id.summary);
        summaryLabel = (TextView) head.findViewById(R.id.summary_label);

        RadioGroup g = new RadioGroup(this);
        all = radio(g, getString(R.string.tools_rg_all));
        album = radio(g, getString(R.string.tools_rg_album));
        folder = radio(g, getString(R.string.tools_rg_folder));
        ((ViewGroup) head.findViewById(R.id.scope)).addView(g);
        all.setChecked(true);
        View.OnClickListener pick = new View.OnClickListener() {
            @Override public void onClick(View v) {
                int kind = v == album ? ToolsPickActivity.ALBUMS : ToolsPickActivity.FOLDERS;
                startActivityForResult(ToolsPickActivity.intent(ReplayGainScanActivity.this, ToolsPickActivity.PURPOSE_RESULT, kind), PICK);
            }
        };
        album.setOnClickListener(pick);
        folder.setOnClickListener(pick);

        start.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { startScan(); }
        });
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { ReplayGainScanService.cancel(ReplayGainScanActivity.this); }
        });
        final Context app = getApplicationContext();
        new Thread(new Runnable() {
            @Override public void run() {
                ReplayGainScanService.loadSummary(app);
                if (Library.songs().isEmpty()) Library.load(app);
                runOnUiThread(new Runnable() {
                    @Override public void run() { if (!isFinishing()) onScanChanged(); }
                });
            }
        }, "rg-summary").start();
    }

    private RadioButton radio(RadioGroup g, String text) {
        RadioButton r = new RadioButton(this);
        r.setText(text);
        r.setTextColor(getColor(R.color.text));
        r.setTextSize(15);
        r.setMinHeight(Math.round(48 * getResources().getDisplayMetrics().density));
        int pad = Math.round(12 * getResources().getDisplayMetrics().density);
        g.setPadding(pad, 0, pad, 0);
        g.addView(r);
        return r;
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        if (req != PICK) return;
        if (res == RESULT_OK && data != null) {
            pickedKind = data.getIntExtra(ToolsPickActivity.EXTRA_KIND, 0);
            pickedKey = data.getStringExtra(ToolsPickActivity.EXTRA_KEY);
            pickedName = data.getStringExtra(ToolsPickActivity.EXTRA_NAME);
        }
        labelScope();
    }

    /** puts the chosen album or folder into its radio button, or falls back to "all" */
    private void labelScope() {
        album.setText(R.string.tools_rg_album);
        folder.setText(R.string.tools_rg_folder);
        if (pickedKey == null) {
            all.setChecked(true);
            return;
        }
        int n = ToolsPickActivity.resolve(pickedKind, pickedKey).size();
        String label = pickedName + " · " + Rows.count(this, n);
        if (pickedKind == ToolsPickActivity.ALBUMS) { album.setText(label); album.setChecked(true); }
        else { folder.setText(label); folder.setChecked(true); }
    }

    @Override
    protected void onResume() {
        super.onResume();
        ReplayGainScanService.setListener(this);
        onScanChanged();
    }

    @Override
    protected void onPause() {
        ReplayGainScanService.setListener(null);
        super.onPause();
    }

    private void startScan() {
        int kind = ReplayGainScanService.ALL;
        String key = null;
        if (!all.isChecked() && pickedKey != null) {
            kind = pickedKind;
            key = pickedKey;
        }
        ReplayGainScanService.start(this, kind, key, rescan.isChecked());
    }

    @Override
    public void onScanChanged() {
        boolean running = ReplayGainScanService.running();
        all.setText(getString(R.string.tools_rg_all_n, Library.songs().size()));
        start.setVisibility(running ? View.GONE : View.VISIBLE);
        cancel.setVisibility(running ? View.VISIBLE : View.GONE);
        progressBox.setVisibility(running ? View.VISIBLE : View.GONE);
        if (running) {
            int total = ReplayGainScanService.total(), done = ReplayGainScanService.done();
            progress.setMax(Math.max(total, 1));
            progress.setProgress(done);
            progressText.setText(total == 0 ? getString(R.string.tools_rg_preparing)
                    : getString(R.string.tools_rg_progress, Math.min(done + 1, total), total) + " · " + ReplayGainScanService.currentName());
        }
        List<ReplayGainScanService.Result> rs = ReplayGainScanService.results();
        adapter.set(rs);
        if (rs.isEmpty() && ReplayGainScanService.stopReason() == null) {
            summary.setVisibility(View.GONE);
            summaryLabel.setVisibility(View.GONE);
            return;
        }
        int ok = 0, skipped = 0, failed = 0, clip = 0;
        for (ReplayGainScanService.Result r : rs) {
            if (r.state == 0) ok++; else if (r.state == 1) skipped++; else failed++;
            if (r.clipping) clip++;
        }
        String s = getString(R.string.tools_rg_summary, ok, skipped, failed);
        if (clip > 0) s += "\n" + getResources().getQuantityString(R.plurals.tools_rg_clipping, clip, clip);
        String stop = ReplayGainScanService.stopReason();
        if (stop != null && !running) s = stop + "\n" + s;
        summary.setText(s);
        summary.setVisibility(View.VISIBLE);
        summaryLabel.setText(running ? R.string.tools_rg_so_far : R.string.tools_rg_last);
        summaryLabel.setVisibility(View.VISIBLE);
    }

    private final class Results extends BaseAdapter {
        private List<ReplayGainScanService.Result> items = new ArrayList<>();

        void set(List<ReplayGainScanService.Result> l) { items = l; notifyDataSetChanged(); }

        @Override public int getCount() { return items.size(); }
        @Override public Object getItem(int i) { return items.get(i); }
        @Override public long getItemId(int i) { return i; }

        @Override
        public View getView(int i, View v, ViewGroup parent) {
            if (v == null) v = LayoutInflater.from(ReplayGainScanActivity.this).inflate(R.layout.tools_rg_row, parent, false);
            ReplayGainScanService.Result r = items.get(i);
            ((TextView) v.findViewById(R.id.title)).setText(new File(r.path).getName());
            TextView sub = (TextView) v.findViewById(R.id.sub);
            TextView gain = (TextView) v.findViewById(R.id.gain);
            if (!Double.isNaN(r.lufs)) {
                String line = String.format(Locale.US, "%.1f LUFS · peak %.1f dBTP", r.lufs, r.peakDb);
                if (r.clipping) line += " · " + getString(R.string.tools_rg_clips);
                if (r.note != null) line += " · " + r.note;
                sub.setText(line);
                sub.setTextColor(getColor(r.clipping || r.state == 2 ? R.color.accent : R.color.text_dim));
                gain.setText(String.format(Locale.US, "%+.1f dB", r.gain));
            } else {
                sub.setText(r.note != null ? r.note : "");
                sub.setTextColor(getColor(r.state == 2 ? R.color.accent : R.color.text_dim));
                gain.setText("");
            }
            return v;
        }
    }
}
