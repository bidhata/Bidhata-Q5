package org.bidhata.player;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.os.Handler;
import android.util.LruCache;
import android.view.View;
import android.view.WindowManager;
import android.widget.AdapterView;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.SeekBar;
import android.widget.TextView;

import org.json.JSONObject;

import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Large cover (or a turning record when there is none), lyrics, visualizer, seek bar,
 * transport, shuffle/repeat and the queue.
 *
 * Battery: everything that moves (record, visualizer, lyrics follow, seek tick) runs only
 * while this screen is in front and music plays; syncMotion() is the one place that decides.
 */
public class NowPlayingActivity extends Activity implements PlaybackService.Listener {

    private ImageView cover, backdrop;
    private View artFrame;
    private VinylView vinyl;
    private VisualizerView visualizer;
    private LyricsView lyricsView;
    private TextView title, artist, quality, elapsed, total;
    private WaveformSeekBar seek;
    private ImageButton toggle, shuffle, repeat, lyricsBtn, vizBtn;
    private final Handler tick = new Handler();
    private boolean dragging, resumed;
    // read by the lyrics thread to skip look-ups nobody waits for any more
    private volatile boolean lyricsShown;
    private volatile long shownTrack = -1;
    private long lyricsFor = -1;
    private SharedPreferences prefs;

    /** colour taken from this song's cover (or record label); 0 = none */
    private int songColour;
    private int accent = CoverColors.AMBER;

    /** covers, colours, tags: one thread; lyrics may wait on the network, so they get their own */
    private final ExecutorService work = Executors.newSingleThreadExecutor();
    private final ExecutorService lyricsWork = Executors.newSingleThreadExecutor();
    private static final LruCache<String, String> qualities = new LruCache<>(64);

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.activity_now_playing);
        PlaybackService.start(this);
        prefs = Prefs.get(this);
        coloursShown = NpSettings.colours(prefs);
        cover = (ImageView) findViewById(R.id.cover);
        backdrop = (ImageView) findViewById(R.id.backdrop);
        artFrame = findViewById(R.id.art_frame);
        vinyl = (VinylView) findViewById(R.id.vinyl);
        visualizer = (VisualizerView) findViewById(R.id.visualizer);
        lyricsView = (LyricsView) findViewById(R.id.lyrics);
        title = (TextView) findViewById(R.id.title);
        artist = (TextView) findViewById(R.id.artist);
        quality = (TextView) findViewById(R.id.quality);
        elapsed = (TextView) findViewById(R.id.elapsed);
        total = (TextView) findViewById(R.id.total);
        seek = (WaveformSeekBar) findViewById(R.id.seek);
        toggle = (ImageButton) findViewById(R.id.toggle);
        shuffle = (ImageButton) findViewById(R.id.shuffle);
        repeat = (ImageButton) findViewById(R.id.repeat);
        lyricsBtn = (ImageButton) findViewById(R.id.lyrics_btn);
        vizBtn = (ImageButton) findViewById(R.id.viz_btn);
        artFrame.setClipToOutline(true);
        // surface_hi vanishes on the darkest backdrops; a faint light line shows on all of them
        seek.setProgressBackgroundTintList(ColorStateList.valueOf(WaveformSeekBar.UNPLAYED));
        artFrame.setContentDescription(getString(R.string.np_lyrics));

        click(R.id.close, new Runnable() { @Override public void run() { finish(); } });
        click(R.id.toggle, new Runnable() { @Override public void run() { svc().toggle(); } });
        click(R.id.next, new Runnable() { @Override public void run() { svc().next(); } });
        click(R.id.prev, new Runnable() { @Override public void run() { svc().previous(); } });
        click(R.id.shuffle, new Runnable() { @Override public void run() { svc().toggleShuffle(); } });
        click(R.id.repeat, new Runnable() { @Override public void run() { svc().cycleRepeat(); } });
        click(R.id.queue, new Runnable() { @Override public void run() { showQueue(); } });
        click(R.id.lyrics_btn, new Runnable() { @Override public void run() { showLyrics(!lyricsShown); } });
        click(R.id.art_frame, new Runnable() { @Override public void run() { showLyrics(true); } });
        click(R.id.viz_btn, new Runnable() { @Override public void run() { toggleVisualizer(); } });
        findViewById(R.id.np_more).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                NpSettings.show(NowPlayingActivity.this, new Runnable() {
                    @Override public void run() { settingsChanged(); }
                });
            }
        });
        lyricsView.setOnBackgroundClick(new View.OnClickListener() {
            @Override public void onClick(View v) { showLyrics(false); }
        });
        lyricsView.setOnSeek(new LyricsView.OnSeek() {
            @Override public void seek(long ms) {
                PlaybackService s = svc();
                if (s == null) return;
                s.seekTo(ms);
                if (!s.isPlaying()) s.resume();
            }
        });

        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean user) {
                if (user) elapsed.setText(time(p * duration() / 1000));
            }
            @Override public void onStartTrackingTouch(SeekBar s) { dragging = true; }
            @Override public void onStopTrackingTouch(SeekBar s) {
                dragging = false;
                if (svc() != null) svc().seekTo(s.getProgress() * duration() / 1000);
            }
        });
        visualizer.setStyle(prefs.getInt(VisualizerView.PREF_STYLE, VisualizerView.BARS));
        vizBtn.setContentDescription(getString(vizWanted() ? R.string.np_visualizer_on : R.string.np_visualizer));
    }

    private PlaybackService svc() { return PlaybackService.get(); }

    private void click(int id, final Runnable r) {
        findViewById(id).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { if (svc() != null) r.run(); }
        });
    }

    private long duration() {
        Track t = current();
        return t != null ? t.durationMs : 0;
    }

    private Track current() {
        PlaybackService s = svc();
        return s != null ? s.current() : null;
    }

    @Override
    public void onPlayerChanged() {
        PlaybackService s = svc();
        Track t = s != null ? s.current() : null;
        if (t == null) {
            finish();
            return;
        }
        if (t.id != shownTrack) {
            shownTrack = t.id;
            showTrack(t);
        }
        boolean on = s.isPlaying();
        toggle.setImageResource(on ? R.drawable.ic_pause : R.drawable.ic_play);
        toggle.setContentDescription(getString(on ? R.string.pause : R.string.play));
        shuffle.setImageTintList(tint(s.isShuffled()));
        shuffle.setContentDescription(getString(s.isShuffled() ? R.string.shuffle_on : R.string.shuffle));
        int r = s.repeatMode();
        repeat.setImageResource(r == PlaybackService.REPEAT_ONE ? R.drawable.ic_repeat_one : R.drawable.ic_repeat);
        repeat.setImageTintList(tint(r != PlaybackService.REPEAT_OFF));
        repeat.setContentDescription(getString(r == PlaybackService.REPEAT_OFF ? R.string.repeat_off
                : r == PlaybackService.REPEAT_ALL ? R.string.repeat_all : R.string.repeat_one));
        tick.removeCallbacks(advance);
        advance.run();
        syncMotion();
    }

    private ColorStateList tint(boolean active) {
        return ColorStateList.valueOf(active ? accent : getColor(R.color.text_dim));
    }

    // ---- a new song ----

    private void showTrack(final Track t) {
        title.setText(t.title);
        title.setSelected(true); // marquee once for long titles
        artist.setText(t.subtitle());
        total.setText(time(t.durationMs));
        showQuality(t);
        loadCover(t);
        seek.setPeaks(null);
        tick.removeCallbacks(waveformLater);
        if (prefs.getBoolean(Waveform.PREF, false)) loadWaveform(t);
        if (lyricsShown) loadLyrics(t);
        else lyricsFor = -1;
    }

    /** The one place covers are read, so a change in Art is a one-line change here. */
    private Bitmap coverOf(Track t) {
        return Art.load(getApplicationContext(), t.albumId, 480);
    }

    /** Cover or record, colour and backdrop: worked out together, off the main thread. */
    private void loadCover(final Track t) {
        final boolean colours = NpSettings.colours(prefs);
        work.execute(new Runnable() {
            @Override public void run() {
                final Bitmap art = coverOf(t);
                final int colour = art != null ? CoverColors.fromBitmap(art) : CoverColors.forTitle(t.title);
                final Bitmap back = Backdrop.make(art, colours ? colour : 0);
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (t.id != shownTrack || isDestroyed()) return;
                        songColour = colour;
                        if (art != null) {
                            cover.setImageBitmap(art);
                            cover.setVisibility(View.VISIBLE);
                            vinyl.setVisibility(View.GONE);
                            vinyl.halt();
                            visualizer.setScrim(true);
                            artFrame.setBackgroundResource(R.drawable.cover_bg);
                            artFrame.setElevation(6 * getResources().getDisplayMetrics().density);
                        } else {
                            cover.setImageDrawable(null);
                            cover.setVisibility(View.GONE);
                            vinyl.setLabel(t.title, t.artist, colour);
                            vinyl.setVisibility(View.VISIBLE);
                            visualizer.setScrim(false);
                            // the record casts no square shadow
                            artFrame.setBackground(null);
                            artFrame.setElevation(0);
                        }
                        backdrop.setImageBitmap(back);
                        applyAccent();
                        syncMotion();
                    }
                });
            }
        });
    }

    private void showQuality(final Track t) {
        String q = qualities.get(t.path);
        if (q != null) {
            setQuality(q);
            return;
        }
        quality.setVisibility(View.INVISIBLE);
        work.execute(new Runnable() {
            @Override public void run() {
                String json = null;
                try { json = Engine.fileMetadata(t.path); } catch (Throwable ignored) { }
                final String text = qualityText(json);
                qualities.put(t.path, text);
                runOnUiThread(new Runnable() {
                    @Override public void run() { if (t.id == shownTrack) setQuality(text); }
                });
            }
        });
    }

    private void setQuality(String q) {
        quality.setText(q);
        quality.setVisibility(q.isEmpty() ? View.INVISIBLE : View.VISIBLE);
    }

    /** "FLAC · 24-bit · 96 kHz", "MP3 · 320 kbps", "DSD64 · 2.8 MHz"; "" if unknown. */
    static String qualityText(String json) {
        if (json == null) return "";
        try {
            JSONObject m = new JSONObject(json);
            String f = m.optString("format", "").toLowerCase(Locale.ROOT);
            int bits = m.optInt("bitDepth", 0), rate = m.optInt("sampleRate", 0), kbps = m.optInt("bitrate", 0);
            if (f.equals("dsf") || f.equals("dff")) {
                if (rate <= 0) return "DSD";
                return "DSD" + Math.round(rate / 44100.0) + " · " + String.format(Locale.ROOT, "%.1f MHz", rate / 1e6);
            }
            String name;
            boolean lossless;
            switch (f) {
                case "m4a": case "mp4": case "alac":
                    lossless = bits > 0;
                    name = lossless ? "ALAC" : "AAC";
                    break;
                case "flac": case "wav": case "aif": case "aiff": case "ape": case "wv": case "tta":
                    lossless = true;
                    name = f.equals("aif") ? "AIFF" : f.equals("wv") ? "WavPack" : f.toUpperCase(Locale.ROOT);
                    break;
                case "":
                    return "";
                default:
                    lossless = false;
                    name = f.equals("ogg") ? "Vorbis" : f.toUpperCase(Locale.ROOT);
            }
            StringBuilder sb = new StringBuilder(name);
            if (lossless) {
                if (bits > 0) sb.append(" · ").append(bits).append("-bit");
                if (rate > 0) sb.append(" · ").append(khz(rate));
            } else {
                if (kbps > 0) sb.append(" · ").append(kbps).append(" kbps");
                else if (rate > 0) sb.append(" · ").append(khz(rate));
            }
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    private static String khz(int hz) {
        return hz % 1000 == 0 ? hz / 1000 + " kHz" : String.format(Locale.ROOT, "%.1f kHz", hz / 1000.0);
    }

    // ---- colours ----

    private void applyAccent() {
        accent = NpSettings.colours(prefs) && songColour != 0 ? songColour : CoverColors.AMBER;
        ColorStateList a = ColorStateList.valueOf(accent);
        toggle.setBackgroundTintList(a);
        seek.setProgressTintList(a);
        seek.setThumbTintList(a);
        seek.setAccent(accent);
        visualizer.setColor(accent);
        lyricsView.setAccent(accent);
        lyricsBtn.setImageTintList(tint(lyricsShown));
        vizBtn.setImageTintList(tint(vizWanted()));
        PlaybackService s = svc();
        if (s != null) {
            shuffle.setImageTintList(tint(s.isShuffled()));
            repeat.setImageTintList(tint(s.repeatMode() != PlaybackService.REPEAT_OFF));
        }
    }

    // ---- lyrics ----

    private void showLyrics(boolean on) {
        if (on == lyricsShown) return;
        lyricsShown = on;
        Track t = current();
        if (on && t != null && lyricsFor != t.id) loadLyrics(t);
        crossfade(on ? lyricsView : artFrame, on ? artFrame : lyricsView);
        lyricsBtn.setImageTintList(tint(on));
        lyricsBtn.setContentDescription(getString(on ? R.string.np_lyrics_hide : R.string.np_lyrics));
        PlaybackService s = svc();
        if (on && s != null) lyricsView.setPosition(s.positionMs(), false);
        tick.removeCallbacks(advance);
        advance.run();
        syncMotion();
    }

    /** A short cross-fade between cover and lyrics (render thread, once). */
    private void crossfade(View in, final View out) {
        // a quick second tap: finish the running fade first, so its end does not hide the wrong view
        in.animate().cancel();
        out.animate().cancel();
        in.setAlpha(0f);
        in.setVisibility(View.VISIBLE);
        in.animate().alpha(1f).setDuration(200);
        out.animate().alpha(0f).setDuration(150).withEndAction(new Runnable() {
            @Override public void run() {
                out.setVisibility(View.GONE);
                out.setAlpha(1f);
            }
        });
    }

    /** Files and tags first (quick, on the work thread); the network only if still wanted. */
    private void loadLyrics(final Track t) {
        lyricsFor = t.id;
        lyricsView.showMessage(getString(R.string.np_lyrics_looking));
        final android.content.Context app = getApplicationContext();
        work.execute(new Runnable() {
            @Override public void run() {
                Lyrics l = LyricsLoader.local(app, t);
                if (l != null) {
                    LyricsLoader.Result r = new LyricsLoader.Result();
                    r.lyrics = l;
                    showLyricsResult(t, r);
                    return;
                }
                lyricsWork.execute(new Runnable() {
                    @Override public void run() {
                        // skipped past while waiting for an earlier download: nobody wants these
                        if (t.id != shownTrack || !lyricsShown) {
                            runOnUiThread(new Runnable() {
                                @Override public void run() { if (lyricsFor == t.id) lyricsFor = -1; }
                            });
                            return;
                        }
                        showLyricsResult(t, LyricsLoader.online(app, t));
                    }
                });
            }
        });
    }

    private void showLyricsResult(final Track t, final LyricsLoader.Result r) {
        runOnUiThread(new Runnable() {
            @Override public void run() {
                if (t.id != shownTrack || isDestroyed()) return;
                if (r.lyrics == null) {
                    lyricsView.showMessage(getString(r.needsWifi ? R.string.np_lyrics_wifi : R.string.np_lyrics_none));
                    return;
                }
                int from = r.lyrics.source == Lyrics.FROM_FILE ? R.string.np_from_file
                        : r.lyrics.source == Lyrics.FROM_TAGS ? R.string.np_from_tags : R.string.np_from_online;
                lyricsView.setLyrics(r.lyrics, getString(from));
                PlaybackService s = svc();
                if (s != null) lyricsView.setPosition(s.positionMs(), false);
                // synced lyrics want the quicker tick
                tick.removeCallbacks(advance);
                advance.run();
            }
        });
    }

    // ---- visualizer ----

    private boolean vizWanted() { return prefs.getBoolean(VisualizerView.PREF_ON, false); }

    private void toggleVisualizer() {
        boolean on = !vizWanted();
        prefs.edit().putBoolean(VisualizerView.PREF_ON, on).apply();
        vizBtn.setImageTintList(tint(on));
        vizBtn.setContentDescription(getString(on ? R.string.np_visualizer_on : R.string.np_visualizer));
        if (on && lyricsShown) showLyrics(false); // it lives on the cover
        else syncMotion();
    }

    // ---- waveform ----

    private void loadWaveform(final Track t) {
        work.execute(new Runnable() {
            @Override public void run() {
                final float[] p = Waveform.cached(getApplicationContext(), t.path);
                final boolean failed = p == null && Waveform.failed(getApplicationContext(), t.path);
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (t.id != shownTrack || isDestroyed()) return;
                        tick.removeCallbacks(waveformLater);
                        if (p != null) seek.setPeaks(p);
                        // not known yet: work it out once the song has been on a moment (skipping
                        // through the queue should not start a decode per song)
                        else if (!failed && resumed) tick.postDelayed(waveformLater, 2500);
                    }
                });
            }
        });
    }

    private final Runnable waveformLater = new Runnable() {
        @Override public void run() {
            final Track t = current();
            if (t == null || t.id != shownTrack || !prefs.getBoolean(Waveform.PREF, false)) return;
            Waveform.request(getApplicationContext(), t.path, new Waveform.Callback() {
                @Override public void done(final String path, final float[] peaks) {
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            Track now = current();
                            if (peaks != null && now != null && now.path.equals(path)
                                    && prefs.getBoolean(Waveform.PREF, false)) seek.setPeaks(peaks);
                        }
                    });
                }
            });
        }
    };

    // ---- settings ----

    private void settingsChanged() {
        visualizer.setStyle(prefs.getInt(VisualizerView.PREF_STYLE, VisualizerView.BARS));
        keepAwake();
        Track t = current();
        if (!prefs.getBoolean(Waveform.PREF, false)) {
            seek.setPeaks(null);
            tick.removeCallbacks(waveformLater);
            Waveform.cancel();
        } else if (t != null && !seek.hasPeaks()) {
            loadWaveform(t);
        }
        // "download missing lyrics" just switched on while the panel says there are none
        if (lyricsShown && t != null && lyricsView.lyrics() == null) loadLyrics(t);
        // album colours also tint the backdrop, which is made together with the cover
        boolean colours = NpSettings.colours(prefs);
        if (colours != coloursShown && t != null) loadCover(t);
        coloursShown = colours;
        applyAccent();
    }

    private boolean coloursShown;

    private void keepAwake() {
        if (resumed && prefs.getBoolean(NpSettings.AWAKE, false))
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    // ---- what moves, and when ----

    /** Starts or stops every animation and poll from the current state. Safe to call often. */
    private void syncMotion() {
        PlaybackService s = svc();
        boolean playing = resumed && s != null && s.isPlaying();
        boolean onCover = !lyricsShown;

        if (!resumed) vinyl.halt();
        else vinyl.setSpinning(playing && onCover && vinyl.getVisibility() == View.VISIBLE);

        boolean viz = vizWanted() && onCover;
        visualizer.setVisibility(viz ? View.VISIBLE : View.GONE);
        // the engine's tap is on only while bars are visible and moving
        visualizer.setRunning(viz && playing);
    }

    /** Seek bar, time and lyrics: twice a second (4x with synced lyrics showing), only while visible and playing. */
    private final Runnable advance = new Runnable() {
        @Override public void run() {
            PlaybackService s = svc();
            if (s == null || s.current() == null) return;
            long d = duration(), p = Math.min(s.positionMs(), d);
            if (!dragging) {
                seek.setProgress(d > 0 ? (int) (p * 1000 / d) : 0);
                elapsed.setText(time(p));
            }
            boolean follow = lyricsShown && lyricsView.synced();
            if (follow) lyricsView.setPosition(s.positionMs(), true);
            if (s.isPlaying() && resumed) tick.postDelayed(this, follow ? 250 : 500);
        }
    };

    private void showQueue() {
        final PlaybackService s = svc();
        ListView list = new ListView(this);
        list.setDivider(null);
        Rows.Songs adapter = new Rows.Songs(this, s.queue());
        Track cur = s.current();
        adapter.playingId = cur != null ? cur.id : -1;
        list.setAdapter(adapter);
        list.setSelection(Math.max(0, s.index() - 2));
        // a fixed height and a Close button: the Q5 may have no Back key, so the way out must be
        // on screen (and tapping above/below the box closes it too)
        list.setLayoutParams(new android.view.ViewGroup.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                (int) (getResources().getDisplayMetrics().heightPixels * 0.55f)));
        android.widget.FrameLayout box = new android.widget.FrameLayout(this);
        box.addView(list);
        final AlertDialog d = new AlertDialog.Builder(this, R.style.Theme_Player_Dialog)
                .setTitle(R.string.up_next).setView(box)
                .setNegativeButton(R.string.close, null).create();
        d.setCanceledOnTouchOutside(true);
        list.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override public void onItemClick(AdapterView<?> p, View v, int pos, long id) {
                s.jumpTo(pos);
                d.dismiss();
            }
        });
        d.show();
    }

    static String time(long ms) {
        long sec = Math.max(0, ms / 1000);
        return sec >= 3600 ? String.format("%d:%02d:%02d", sec / 3600, sec / 60 % 60, sec % 60)
                : String.format("%d:%02d", sec / 60, sec % 60);
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        keepAwake();
        long before = shownTrack;
        PlaybackService.addListener(this);
        onPlayerChanged();
        // same song as before the pause: pick up a waveform that was not started yet
        Track t = current();
        if (t != null && t.id == before && prefs.getBoolean(Waveform.PREF, false) && !seek.hasPeaks())
            loadWaveform(t);
    }

    @Override
    protected void onPause() {
        resumed = false;
        PlaybackService.removeListener(this);
        tick.removeCallbacks(advance);
        tick.removeCallbacks(waveformLater);
        Waveform.cancel();
        syncMotion();
        keepAwake();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        work.shutdownNow();
        lyricsWork.shutdownNow();
        super.onDestroy();
    }
}
