package org.bidhata.player;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.SeekBar;
import android.widget.TextView;

/** Large cover, seek bar, transport, shuffle/repeat and the queue. */
public class NowPlayingActivity extends Activity implements PlaybackService.Listener {

    private ImageView cover, backdrop;
    private TextView title, artist, elapsed, total;
    private SeekBar seek;
    private ImageButton toggle, shuffle, repeat;
    private final Handler tick = new Handler();
    private boolean dragging;
    private long shownTrack = -1;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.activity_now_playing);
        PlaybackService.start(this);
        cover = (ImageView) findViewById(R.id.cover);
        backdrop = (ImageView) findViewById(R.id.backdrop);
        title = (TextView) findViewById(R.id.title);
        artist = (TextView) findViewById(R.id.artist);
        elapsed = (TextView) findViewById(R.id.elapsed);
        total = (TextView) findViewById(R.id.total);
        seek = (SeekBar) findViewById(R.id.seek);
        toggle = (ImageButton) findViewById(R.id.toggle);
        shuffle = (ImageButton) findViewById(R.id.shuffle);
        repeat = (ImageButton) findViewById(R.id.repeat);

        click(R.id.close, new Runnable() { @Override public void run() { finish(); } });
        click(R.id.toggle, new Runnable() { @Override public void run() { svc().toggle(); } });
        click(R.id.next, new Runnable() { @Override public void run() { svc().next(); } });
        click(R.id.prev, new Runnable() { @Override public void run() { svc().previous(); } });
        click(R.id.shuffle, new Runnable() { @Override public void run() { svc().toggleShuffle(); } });
        click(R.id.repeat, new Runnable() { @Override public void run() { svc().cycleRepeat(); } });
        click(R.id.queue, new Runnable() { @Override public void run() { showQueue(); } });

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
    }

    private PlaybackService svc() { return PlaybackService.get(); }

    private void click(int id, final Runnable r) {
        findViewById(id).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { if (svc() != null) r.run(); }
        });
    }

    private long duration() {
        Track t = svc() != null ? svc().current() : null;
        return t != null ? t.durationMs : 0;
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
            title.setText(t.title);
            title.setSelected(true); // marquee once for long titles
            artist.setText(t.subtitle());
            total.setText(time(t.durationMs));
            Art.into(this, cover, t.albumId, 480, R.drawable.a_music);
            loadBackdrop(t);
        }
        boolean on = s.isPlaying();
        toggle.setImageResource(on ? R.drawable.ic_pause : R.drawable.ic_play);
        toggle.setContentDescription(getString(on ? R.string.pause : R.string.play));
        shuffle.setImageTintList(android.content.res.ColorStateList.valueOf(
                getColor(s.isShuffled() ? R.color.accent : R.color.text_dim)));
        shuffle.setContentDescription(getString(s.isShuffled() ? R.string.shuffle_on : R.string.shuffle));
        int r = s.repeatMode();
        repeat.setImageResource(r == PlaybackService.REPEAT_ONE ? R.drawable.ic_repeat_one : R.drawable.ic_repeat);
        repeat.setImageTintList(android.content.res.ColorStateList.valueOf(
                getColor(r == PlaybackService.REPEAT_OFF ? R.color.text_dim : R.color.accent)));
        repeat.setContentDescription(getString(r == PlaybackService.REPEAT_OFF ? R.string.repeat_off
                : r == PlaybackService.REPEAT_ALL ? R.string.repeat_all : R.string.repeat_one));
        tick.removeCallbacks(advance);
        advance.run();
    }

    /** Seek bar and time: twice a second, only while this screen is visible and music plays. */
    private final Runnable advance = new Runnable() {
        @Override public void run() {
            PlaybackService s = svc();
            if (s == null || s.current() == null) return;
            long d = duration(), p = Math.min(s.positionMs(), d);
            if (!dragging) {
                seek.setProgress(d > 0 ? (int) (p * 1000 / d) : 0);
                elapsed.setText(time(p));
            }
            if (s.isPlaying()) tick.postDelayed(this, 500);
        }
    };

    /** A blurred, darkened copy of the cover: shrink to a few pixels, stretch back (bilinear). */
    private void loadBackdrop(final Track t) {
        backdrop.setImageDrawable(null);
        new Thread(new Runnable() {
            @Override public void run() {
                Bitmap art = Art.load(getApplicationContext(), t.albumId, 320);
                if (art == null) return;
                Bitmap tiny = Bitmap.createScaledBitmap(art, 12, 20, true);
                final Bitmap soft = Bitmap.createScaledBitmap(tiny, 48, 80, true);
                new Canvas(soft).drawColor(Color.argb(170, 0, 0, 0));
                runOnUiThread(new Runnable() {
                    @Override public void run() { if (t.id == shownTrack) backdrop.setImageBitmap(soft); }
                });
            }
        }, "backdrop").start();
    }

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
        PlaybackService.addListener(this);
        onPlayerChanged();
    }

    @Override
    protected void onPause() {
        PlaybackService.removeListener(this);
        tick.removeCallbacks(advance);
        super.onPause();
    }
}
