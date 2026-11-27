package org.bidhata.player;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.LayoutInflater;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * The cover of one album (or, for untagged songs, of one folder): pick an image file, or search
 * MusicBrainz / iTunes / Deezer and choose from a grid. The chosen picture is scaled to 800 px
 * and kept in CoverStore.downloaded, where it wins over the file's own cover.
 */
public class CoverSearchActivity extends Activity {

    static final String EXTRA_PATH = "path", EXTRA_TRACK = "track", EXTRA_ALBUM_ID = "album_id";
    static final String PREF_ONLINE = "tools.cover.online", PREF_WIFI = "tools.cover.wifi_only";
    private static final int PICK_IMAGE = 1;

    private final Handler main = new Handler(Looper.getMainLooper());
    private Track track;
    private File dest;
    private ImageView current;
    private TextView status, removeBtn;
    private View busy, searchBtn;
    private EditText qArtist, qAlbum;
    private LinearLayout grid;
    private LinearLayout gridRow;
    private volatile boolean destroyed;
    private boolean searching, saving;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        String path = getIntent().getStringExtra(EXTRA_PATH);
        if (path == null) { finish(); return; }
        // the song as the caller knew it: the library may be empty if Android restarted us
        String[] tag = getIntent().getStringArrayExtra(EXTRA_TRACK);
        track = Tools.track(path);
        if (track == null) track = tag != null && tag.length == 3
                ? new Track(-1, path, tag[0], tag[1], tag[2], getIntent().getLongExtra(EXTRA_ALBUM_ID, -1), 0)
                : new Track(-1, path, null, "", "", -1, 0);
        dest = CoverStore.downloaded(this, CoverStore.albumKey(track));
        setContentView(R.layout.tools_cover);
        Tools.back(this);

        ((TextView) findViewById(R.id.page_title)).setText(R.string.tools_cover_art);
        current = (ImageView) findViewById(R.id.current);
        status = (TextView) findViewById(R.id.status);
        busy = findViewById(R.id.busy);
        grid = (LinearLayout) findViewById(R.id.grid);
        removeBtn = (TextView) findViewById(R.id.remove);
        searchBtn = findViewById(R.id.search);

        // what the cover belongs to, and how many songs share it
        boolean realAlbum = !track.album.isEmpty() && !track.album.equals(new File(track.folder()).getName());
        ((TextView) findViewById(R.id.album)).setText(realAlbum ? track.album : new File(track.folder()).getName());
        ((TextView) findViewById(R.id.artist)).setText(track.artist.isEmpty() ? getString(R.string.tools_unknown_artist) : track.artist);
        String key = CoverStore.albumKey(track);
        int n = 0;
        for (Track t : Library.songs()) if (CoverStore.albumKey(t).equals(key)) n++;
        n = Math.max(n, 1);
        ((TextView) findViewById(R.id.applies)).setText(realAlbum
                ? getResources().getQuantityString(R.plurals.tools_applies, n, n)
                : getResources().getQuantityString(R.plurals.tools_applies_folder, n, n));

        ToolsNames.Guess g = ToolsNames.fromPath(track.path);
        qArtist = field(R.id.q_artist, R.string.tools_tag_artist, track.artist.isEmpty() ? g.artist : track.artist);
        qAlbum = field(R.id.q_album, R.string.tools_tag_album, realAlbum ? track.album : g.title);
        qAlbum.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);

        findViewById(R.id.choose).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { chooseFile(); }
        });
        removeBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { confirmRemove(); }
        });
        searchBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { search(); }
        });

        final SharedPreferences p = Prefs.get(this);
        Switch online = (Switch) findViewById(R.id.online);
        Switch wifi = (Switch) findViewById(R.id.wifi);
        online.setChecked(p.getBoolean(PREF_ONLINE, false));
        wifi.setChecked(p.getBoolean(PREF_WIFI, true));
        online.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton v, boolean on) {
                p.edit().putBoolean(PREF_ONLINE, on).apply();
                showOnline();
            }
        });
        wifi.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton v, boolean on) { p.edit().putBoolean(PREF_WIFI, on).apply(); }
        });
        showOnline();
        showCurrent();
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        super.onDestroy();
    }

    private EditText field(int id, int label, String value) {
        View row = findViewById(id);
        ((TextView) row.findViewById(R.id.label)).setText(label);
        EditText e = (EditText) row.findViewById(R.id.field);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        e.setContentDescription(getString(label));
        e.setText(value);
        return e;
    }

    private void showOnline() {
        boolean on = Prefs.get(this).getBoolean(PREF_ONLINE, false);
        findViewById(R.id.search_box).setVisibility(on ? View.VISIBLE : View.GONE);
        findViewById(R.id.wifi).setVisibility(on ? View.VISIBLE : View.GONE);
        findViewById(R.id.online_note).setVisibility(on ? View.GONE : View.VISIBLE);
    }

    /** Shows the cover the player uses now: ours, else the file's own, else Android's. */
    private void showCurrent() {
        removeBtn.setVisibility(dest.exists() ? View.VISIBLE : View.GONE);
        final Context app = getApplicationContext();
        final Track t = track;
        final File d = dest;
        new Thread(new Runnable() {
            @Override public void run() {
                Bitmap b = d.exists() ? CoverSearch.decode(d, 240) : null;
                if (b == null) {
                    byte[] img = Engine.embeddedCover(t.path);
                    if (img != null) {
                        BitmapFactory.Options o = new BitmapFactory.Options();
                        o.inJustDecodeBounds = true;
                        BitmapFactory.decodeByteArray(img, 0, img.length, o);
                        int s = 1;
                        while (Math.min(o.outWidth, o.outHeight) / (s * 2) >= 240) s *= 2;
                        o = new BitmapFactory.Options();
                        o.inSampleSize = s;
                        b = BitmapFactory.decodeByteArray(img, 0, img.length, o);
                    }
                }
                if (b == null && t.albumId >= 0) b = Art.load(app, t.albumId, 240);
                final Bitmap got = b;
                main.post(new Runnable() {
                    @Override public void run() {
                        if (destroyed) return;
                        if (got != null) {
                            current.setScaleType(ImageView.ScaleType.CENTER_CROP);
                            current.setImageBitmap(got);
                        } else {
                            current.setScaleType(ImageView.ScaleType.CENTER);
                            current.setImageResource(R.drawable.a_music);
                        }
                    }
                });
            }
        }, "cover-current").start();
    }

    // ---- from a file ----

    private void chooseFile() {
        Intent i = new Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE);
        try {
            startActivityForResult(Intent.createChooser(i, getString(R.string.tools_choose_image)), PICK_IMAGE);
        } catch (ActivityNotFoundException e) {
            status(R.string.tools_no_picker);
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        if (req != PICK_IMAGE || res != RESULT_OK || data == null || data.getData() == null) return;
        final Uri uri = data.getData();
        final Context app = getApplicationContext();
        setBusy(true, R.string.tools_saving_cover);
        new Thread(new Runnable() {
            @Override public void run() {
                boolean ok = false;
                File tmp = new File(app.getCacheDir(), "picked.tmp");
                try {
                    InputStream in = app.getContentResolver().openInputStream(uri);
                    if (in != null) {
                        OutputStream out = new FileOutputStream(tmp);
                        try {
                            byte[] buf = new byte[16384];
                            int n;
                            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                        } finally {
                            out.close();
                            in.close();
                        }
                        ok = CoverSearch.saveScaled(tmp, dest);
                    }
                } catch (IOException | SecurityException e) {
                    ok = false;
                } finally {
                    tmp.delete();
                }
                saved(ok);
            }
        }, "cover-pick").start();
    }

    private void saved(final boolean ok) {
        main.post(new Runnable() {
            @Override public void run() {
                if (destroyed) return;
                saving = false;
                setBusy(false, ok ? R.string.tools_cover_saved : R.string.tools_cover_failed);
                if (ok) {
                    Art.forget(); // library, Now playing and lock screen show the new cover at once
                    showCurrent();
                }
            }
        });
    }

    private void confirmRemove() {
        Tools.show(new AlertDialog.Builder(this, R.style.Theme_Player_Dialog)
                .setMessage(R.string.tools_remove_cover_q)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.tools_remove_cover, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        dest.delete();
                        Art.forget();
                        showCurrent();
                    }
                }));
    }

    // ---- online ----

    private void search() {
        if (searching || saving) return;
        final String artist = qArtist.getText().toString().trim();
        final String album = qAlbum.getText().toString().trim();
        if (album.isEmpty()) {
            qAlbum.setError(getString(R.string.tools_need_album));
            qAlbum.requestFocus();
            return;
        }
        boolean wifiOnly = Prefs.get(this).getBoolean(PREF_WIFI, true);
        if (!Tools.online(this, wifiOnly)) {
            status(wifiOnly ? R.string.tools_no_wifi : R.string.tools_offline);
            return;
        }
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        imm.hideSoftInputFromWindow(qAlbum.getWindowToken(), 0);
        grid.removeAllViews();
        gridRow = null;
        searching = true;
        setBusy(true, R.string.tools_searching);
        final File tmp = getCacheDir();
        new Thread(new Runnable() {
            @Override public void run() {
                int found = 0;
                String err = null;
                try {
                    found = CoverSearch.search(artist, album, tmp, new CoverSearch.Sink() {
                        @Override public void found(final CoverSearch.Candidate c) {
                            main.post(new Runnable() {
                                @Override public void run() { if (!destroyed) addCell(c); }
                            });
                        }
                        @Override public boolean cancelled() { return destroyed; }
                    });
                } catch (IOException e) {
                    err = e.getMessage();
                }
                final int n = found;
                final String error = err;
                main.post(new Runnable() {
                    @Override public void run() {
                        if (destroyed) return;
                        searching = false;
                        setBusy(false, 0);
                        if (error != null) status.setText(getString(R.string.tools_search_failed, error));
                        else status.setText(n == 0 ? getString(R.string.tools_no_covers)
                                : getResources().getQuantityString(R.plurals.tools_covers_found, n, n));
                    }
                });
            }
        }, "cover-search").start();
    }

    private void addCell(final CoverSearch.Candidate c) {
        if (gridRow == null || gridRow.getChildCount() == 3) {
            gridRow = new LinearLayout(this);
            gridRow.setOrientation(LinearLayout.HORIZONTAL);
            gridRow.setWeightSum(3);
            grid.addView(gridRow);
        }
        View cell = LayoutInflater.from(this).inflate(R.layout.tools_cover_cell, gridRow, false);
        ((ImageView) cell.findViewById(R.id.cover)).setImageBitmap(c.thumb);
        ((TextView) cell.findViewById(R.id.title)).setText(c.title);
        ((TextView) cell.findViewById(R.id.sub)).setText(c.source);
        cell.setContentDescription(getString(R.string.tools_use_cover, c.title, c.artist, c.source));
        cell.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { choose(c); }
        });
        gridRow.addView(cell);
    }

    private void choose(final CoverSearch.Candidate c) {
        if (saving) return;
        saving = true;
        setBusy(true, R.string.tools_saving_cover);
        final File tmp = getCacheDir();
        new Thread(new Runnable() {
            @Override public void run() {
                boolean ok;
                try {
                    ok = CoverSearch.saveCandidate(c, tmp, dest);
                } catch (IOException e) {
                    ok = false;
                }
                saved(ok);
            }
        }, "cover-save").start();
    }

    private void setBusy(boolean on, int message) {
        busy.setVisibility(on ? View.VISIBLE : View.GONE);
        searchBtn.setEnabled(!on);
        searchBtn.setAlpha(on ? 0.5f : 1f);
        status(message);
    }

    private void status(int message) {
        status.setText(message == 0 ? "" : getString(message));
        // the status sits next to the search button; without online search show it as a toast
        if (message != 0 && findViewById(R.id.search_box).getVisibility() != View.VISIBLE) {
            android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_SHORT).show();
        }
    }
}
