package org.bidhata.pdf;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.text.TextUtils;
import android.text.format.Formatter;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** App start: recent books with their page, then every PDF the media scanner knows about. */
public class LibraryActivity extends Activity {

    private static final int REQ_STORAGE = 1;

    /** One line in the list: a heading (uri == null) or a document. */
    private static final class Item {
        final String title, sub, uri;
        final boolean heading;
        Item(String title, String sub, String uri, boolean heading) {
            this.title = title;
            this.sub = sub;
            this.uri = uri;
            this.heading = heading;
        }
    }

    private final List<Item> items = new ArrayList<Item>();
    private List<Item> scanned;   // null until the first scan is done
    private boolean stale;
    private boolean noPermission;
    private Adapter adapter;
    private Thread scanner;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(16), dp(16), dp(16), 0);
        col.addView(titleRow());
        ListView list = new ListView(this);
        list.setDivider(null);
        list.setSelector(android.R.color.transparent);
        list.setClipToPadding(false);
        list.setPadding(0, 0, 0, dp(24));
        adapter = new Adapter();
        list.setAdapter(adapter);
        list.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override public void onItemClick(AdapterView<?> p, View v, int pos, long id) {
                Item it = items.get(pos);
                if (it.heading) return;
                if (it.uri == null) {
                    if (noPermission) askPermission();
                    return;
                }
                startActivity(ReaderActivity.intent(LibraryActivity.this, Uri.parse(it.uri)));
            }
        });
        col.addView(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        setContentView(col);
    }

    @Override
    protected void onResume() {
        super.onResume();
        // recent pages change after every read; the scan runs once per visit
        if (checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED) {
            noPermission = false;
            if (scanned == null || stale) scan();
        } else {
            noPermission = true;
        }
        rebuild();
    }

    @Override
    protected void onStop() {
        super.onStop();
        // pick up new files next time; the old list stays up meanwhile
        stale = true;
    }

    private void askPermission() {
        requestPermissions(new String[] {Manifest.permission.READ_EXTERNAL_STORAGE}, REQ_STORAGE);
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] results) {
        // onResume follows and scans if it was granted
    }

    private void scan() {
        if (scanner != null) return;
        stale = false;
        final Context app = getApplicationContext();
        scanner = new Thread("pdf-scan") {
            @Override public void run() {
                final List<Item> found = query(app);
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        scanner = null;
                        scanned = found;
                        if (!isDestroyed()) rebuild();
                    }
                });
            }
        };
        scanner.start();
    }

    /** All PDFs in the media database (internal storage and the SD card), by name. */
    private static List<Item> query(Context c) {
        List<Item> out = new ArrayList<Item>();
        Set<String> seen = new HashSet<String>();
        String internal = Environment.getExternalStorageDirectory().getAbsolutePath();
        Cursor cur = null;
        try {
            cur = c.getContentResolver().query(MediaStore.Files.getContentUri("external"),
                    new String[] {MediaStore.Files.FileColumns.DATA, MediaStore.Files.FileColumns.SIZE},
                    MediaStore.Files.FileColumns.MIME_TYPE + "=? OR "
                            + MediaStore.Files.FileColumns.DATA + " LIKE ?",
                    new String[] {"application/pdf", "%.pdf"}, null);
            while (cur != null && cur.moveToNext()) {
                String path = cur.getString(0);
                if (path == null || !seen.add(path)) continue;
                File f = new File(path);
                if (!f.isFile()) continue;
                String name = f.getName();
                if (name.toLowerCase(Locale.ROOT).endsWith(".pdf")) name = name.substring(0, name.length() - 4);
                File parent = f.getParentFile();
                String where = path.startsWith(internal) ? (parent == null ? "" : parent.getName())
                        : c.getString(R.string.sd_card) + (parent == null ? "" : " · " + parent.getName());
                String sub = where + " · " + Formatter.formatShortFileSize(c, f.length());
                out.add(new Item(name, sub, Uri.fromFile(f).toString(), false));
            }
        } catch (RuntimeException e) {
            // media provider not ready: show what we have
        } finally {
            if (cur != null) cur.close();
        }
        Collections.sort(out, new Comparator<Item>() {
            @Override public int compare(Item a, Item b) { return a.title.compareToIgnoreCase(b.title); }
        });
        return out;
    }

    private void rebuild() {
        items.clear();
        List<Store.Recent> rec = Store.recent(this);
        if (!rec.isEmpty()) {
            items.add(new Item(getString(R.string.recent), null, null, true));
            for (Store.Recent r : rec) {
                String sub = r.count > 0 ? getString(R.string.recent_page, r.page + 1, r.count) : null;
                items.add(new Item(r.title, sub, r.uri, false));
            }
        }
        items.add(new Item(getString(R.string.all_pdfs), null, null, true));
        if (noPermission) {
            items.add(new Item(getString(R.string.need_storage), getString(R.string.need_storage_sub), null, false));
        } else if (scanned == null) {
            items.add(new Item(getString(R.string.scanning), null, null, false));
        } else if (scanned.isEmpty()) {
            items.add(new Item(getString(R.string.none_found), null, null, false));
        } else {
            items.addAll(scanned);
        }
        adapter.notifyDataSetChanged();
    }

    private final class Adapter extends BaseAdapter {
        @Override public int getCount() { return items.size(); }
        @Override public Object getItem(int i) { return items.get(i); }
        @Override public long getItemId(int i) { return i; }
        @Override public int getViewTypeCount() { return 2; }
        @Override public int getItemViewType(int i) { return items.get(i).heading ? 0 : 1; }
        @Override public boolean isEnabled(int i) { return !items.get(i).heading; }

        @Override
        public View getView(int i, View v, ViewGroup parent) {
            Item it = items.get(i);
            if (it.heading) {
                TextView t = v instanceof TextView ? (TextView) v : heading();
                t.setText(it.title);
                return t;
            }
            LinearLayout r = v instanceof LinearLayout ? (LinearLayout) v : row();
            ((TextView) r.getChildAt(0)).setText(it.title);
            TextView s = (TextView) r.getChildAt(1);
            s.setText(it.sub);
            s.setVisibility(TextUtils.isEmpty(it.sub) ? View.GONE : View.VISIBLE);
            return r;
        }
    }

    // ---- same building blocks as Bidhata Home's settings pages ----

    private int dp(float v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    /** Serif page title with a back arrow: the Q5 may have no Back key. */
    private View titleRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, 0, 0, dp(12));
        ImageButton back = new ImageButton(this);
        back.setImageResource(R.drawable.ic_back);
        TypedValue tv = new TypedValue();
        getTheme().resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true);
        back.setBackgroundResource(tv.resourceId);
        back.setContentDescription(getString(R.string.back));
        back.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        row.addView(back, new LinearLayout.LayoutParams(dp(48), dp(48)));
        TextView t = new TextView(this);
        t.setText(R.string.library_title);
        t.setTextColor(getColor(R.color.text));
        t.setTextSize(26);
        t.setTypeface(Typeface.SERIF);
        t.setPadding(dp(4), 0, 0, 0);
        row.addView(t);
        return row;
    }

    private TextView heading() {
        TextView t = new TextView(this);
        t.setTextColor(getColor(R.color.accent));
        t.setTextSize(13);
        t.setPadding(dp(4), dp(14), 0, dp(6));
        return t;
    }

    private LinearLayout row() {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.VERTICAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setMinimumHeight(dp(64));
        // the ListView gives no margins, so the tile sits inside an inset (set before the padding)
        r.setBackground(new android.graphics.drawable.InsetDrawable(getDrawable(R.drawable.tile_bg), 0, dp(4), 0, dp(4)));
        r.setPadding(dp(14), dp(14), dp(14), dp(14));
        TextView l = new TextView(this);
        l.setTextColor(getColor(R.color.text));
        l.setTextSize(15);
        l.setMaxLines(2);
        l.setEllipsize(TextUtils.TruncateAt.END);
        r.addView(l);
        TextView s = new TextView(this);
        s.setTextColor(getColor(R.color.text_dim));
        s.setTextSize(12);
        s.setSingleLine(true);
        s.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        r.addView(s);
        return r;
    }
}
