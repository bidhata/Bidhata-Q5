package org.bidhata.player;

import android.app.Activity;
import android.content.Intent;
import android.os.Handler;
import android.view.View;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;

/**
 * The bar at the bottom of list screens. Follows the service while its screen is visible; the
 * progress line ticks once a second and only while playing.
 */
final class MiniPlayer implements PlaybackService.Listener {

    private final Activity a;
    private final View root;
    private final ImageView cover;
    private final TextView title, sub;
    private final ImageButton toggle;
    private final ProgressBar progress;
    private final Handler tick = new Handler();
    private long shownTrack = -1;

    MiniPlayer(final Activity a) {
        this.a = a;
        root = a.findViewById(R.id.mini);
        cover = (ImageView) a.findViewById(R.id.mini_cover);
        title = (TextView) a.findViewById(R.id.mini_title);
        sub = (TextView) a.findViewById(R.id.mini_sub);
        toggle = (ImageButton) a.findViewById(R.id.mini_toggle);
        progress = (ProgressBar) a.findViewById(R.id.mini_progress);
        toggle.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                PlaybackService s = PlaybackService.get();
                if (s != null) s.toggle();
            }
        });
        a.findViewById(R.id.mini_open).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { a.startActivity(new Intent(a, NowPlayingActivity.class)); }
        });
    }

    void resume() {
        PlaybackService.addListener(this);
        onPlayerChanged();
    }

    void pause() {
        PlaybackService.removeListener(this);
        tick.removeCallbacks(advance);
    }

    @Override
    public void onPlayerChanged() {
        PlaybackService s = PlaybackService.get();
        Track t = s != null ? s.current() : null;
        root.setVisibility(t == null ? View.GONE : View.VISIBLE);
        if (t == null) return;
        if (t.id != shownTrack) {
            shownTrack = t.id;
            title.setText(t.title);
            sub.setText(t.subtitle());
            Art.into(a, cover, t.albumId, 128, R.drawable.a_music);
        }
        toggle.setImageResource(s.isPlaying() ? R.drawable.ic_pause : R.drawable.ic_play);
        toggle.setContentDescription(a.getString(s.isPlaying() ? R.string.pause : R.string.play));
        tick.removeCallbacks(advance);
        advance.run();
    }

    private final Runnable advance = new Runnable() {
        @Override public void run() {
            PlaybackService s = PlaybackService.get();
            Track t = s != null ? s.current() : null;
            if (t == null) return;
            progress.setProgress(t.durationMs > 0 ? (int) (s.positionMs() * 1000 / t.durationMs) : 0);
            if (s.isPlaying()) tick.postDelayed(this, 1000);
        }
    };
}
