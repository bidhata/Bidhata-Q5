package org.bidhata.player;

import android.app.Notification;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Owns the engine and the play queue. Every engine call runs on one worker thread ("engine");
 * screens talk to this service on the main thread and listen for changes.
 *
 * Battery: the engine is polled only while playing, and only as often as needed to notice the
 * end of the track (at most once a second). Nothing runs while paused.
 */
public class PlaybackService extends Service {

    static final String TAG = "BidhataPlayer";
    static final String ACTION_TOGGLE = "org.bidhata.player.TOGGLE";
    static final String ACTION_NEXT = "org.bidhata.player.NEXT";
    static final String ACTION_PREV = "org.bidhata.player.PREV";
    /** adb / launcher: play every song in a folder, extra "folder" */
    static final String ACTION_PLAY_FOLDER = "org.bidhata.player.PLAY_FOLDER";
    /** adb tests: seek, extra "ms" (negative = from the end of the song) */
    static final String ACTION_SEEK = "org.bidhata.player.SEEK";

    static final int REPEAT_OFF = 0, REPEAT_ALL = 1, REPEAT_ONE = 2;

    interface Listener { void onPlayerChanged(); }

    private static PlaybackService instance;

    /** The running service, or null. Main thread only. */
    static PlaybackService get() { return instance; }

    /** Make sure the service runs (screens call this before using get()). */
    static void start(Context c) { c.startService(new Intent(c, PlaybackService.class)); }

    private final Handler main = new Handler(Looper.getMainLooper());
    private HandlerThread engineThread;
    private Handler engine;
    // static: screens subscribe in onResume, which can run before the service has started
    private static final List<Listener> listeners = new CopyOnWriteArrayList<>();

    // queue state: written on the main thread only
    private final List<Track> queue = new ArrayList<>();
    private List<Track> unshuffled;
    private int index = -1;
    private int repeat = REPEAT_OFF;
    // read by the engine thread too
    private volatile boolean playing;
    private boolean pausedByFocus;

    // engine-thread state
    private boolean nextQueued;
    private String expectedNext;
    private volatile long lastPositionMs;
    private volatile long lastPositionAt;

    private MediaSession session;
    private AudioManager audio;
    private boolean noisyRegistered;
    private boolean foreground;

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        audio = (AudioManager) getSystemService(AUDIO_SERVICE);
        engineThread = new HandlerThread("engine");
        engineThread.start();
        engine = new Handler(engineThread.getLooper());
        engine.post(new Runnable() {
            @Override public void run() {
                Log.i(TAG, "engine init " + Engine.nativeInit(getApplicationContext()));
                SoundSettings.applyAll(getApplicationContext());
            }
        });
        session = new MediaSession(this, "BidhataPlayer");
        session.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS | MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS);
        session.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { resume(); }
            @Override public void onPause() { pause(); }
            @Override public void onSkipToNext() { next(); }
            @Override public void onSkipToPrevious() { previous(); }
            @Override public void onSeekTo(long ms) { seekTo(ms); }
            @Override public void onStop() { pause(); }
        });
        Intent open = getPackageManager().getLaunchIntentForPackage(getPackageName());
        if (open != null) session.setSessionActivity(PendingIntent.getActivity(this, 0, open, 0));
        // screens that opened before the service existed: refresh them now
        for (Listener l : listeners) l.onPlayerChanged();
    }

    @Override
    public int onStartCommand(Intent i, int flags, int startId) {
        String a = i != null ? i.getAction() : null;
        if (ACTION_TOGGLE.equals(a)) toggle();
        else if (ACTION_NEXT.equals(a)) next();
        else if (ACTION_PREV.equals(a)) previous();
        else if (ACTION_PLAY_FOLDER.equals(a)) playFolder(i.getStringExtra("folder"));
        else if (ACTION_SEEK.equals(a) && current() != null) {
            long ms = i.getLongExtra("ms", 0);
            seekTo(ms < 0 ? current().durationMs + ms : ms);
        }
        return START_NOT_STICKY;
    }

    @Override
    public IBinder onBind(Intent i) { return null; }

    @Override
    public void onDestroy() {
        reportSongChange(null);
        instance = null;
        unregisterNoisy();
        audio.abandonAudioFocus(focus);
        session.release();
        engine.post(new Runnable() {
            @Override public void run() { Engine.stop(); }
        });
        engineThread.quitSafely();
        super.onDestroy();
    }

    // ---- what screens read (main thread) ----

    static void addListener(Listener l) { if (!listeners.contains(l)) listeners.add(l); }
    static void removeListener(Listener l) { listeners.remove(l); }
    boolean isPlaying() { return playing; }
    int repeatMode() { return repeat; }
    boolean isShuffled() { return unshuffled != null; }
    List<Track> queue() { return Collections.unmodifiableList(queue); }
    int index() { return index; }
    Track current() { return index >= 0 && index < queue.size() ? queue.get(index) : null; }

    /** Current position, extrapolated between engine reports (no engine call per frame). */
    long positionMs() {
        if (!playing) return lastPositionMs;
        return lastPositionMs + (SystemClock.elapsedRealtime() - lastPositionAt);
    }

    // ---- commands (main thread) ----

    void play(List<Track> tracks, int start) {
        if (tracks.isEmpty()) return;
        queue.clear();
        queue.addAll(tracks);
        unshuffled = null;
        startAt(Math.max(0, Math.min(start, queue.size() - 1)));
    }

    void toggle() {
        if (playing) pause(); else resume();
    }

    void pause() {
        if (!playing) return;
        playing = false;
        listenStop();
        engine.post(new Runnable() {
            @Override public void run() { Engine.pause(); readPosition(); }
        });
        unregisterNoisy();
        changed();
    }

    void resume() {
        if (current() == null) return;
        if (!requestFocus()) return;
        playing = true;
        listenStart();
        engine.post(new Runnable() {
            @Override public void run() { Engine.resume(); readPosition(); schedulePoll(); }
        });
        registerNoisy();
        changed();
    }

    void next() {
        int n = following(index, true);
        if (n >= 0) startAt(n);
    }

    /** Back to the start of the song, or to the previous song in the first 3 seconds. */
    void previous() {
        if (positionMs() > 3000 || index <= 0) seekTo(0);
        else startAt(index - 1);
    }

    void seekTo(final long ms) {
        lastPositionMs = ms;
        lastPositionAt = SystemClock.elapsedRealtime();
        engine.post(new Runnable() {
            @Override public void run() { Engine.seek(ms / 1000.0); }
        });
        changed();
    }

    void cycleRepeat() {
        repeat = (repeat + 1) % 3;
        requeueNext();
        changed();
    }

    void toggleShuffle() {
        Track cur = current();
        if (unshuffled == null) {
            unshuffled = new ArrayList<>(queue);
            queue.remove(index);
            Collections.shuffle(queue, new Random());
            queue.add(0, cur);
            index = 0;
        } else {
            queue.clear();
            queue.addAll(unshuffled);
            unshuffled = null;
            index = queue.indexOf(cur);
        }
        requeueNext();
        changed();
    }

    /** Play a song that is already in the queue. */
    void jumpTo(int i) {
        if (i >= 0 && i < queue.size()) startAt(i);
    }

    private void playFolder(final String folder) {
        if (folder == null) return;
        new Thread(new Runnable() {
            @Override public void run() {
                List<Track> all = Library.songs().isEmpty() ? Library.load(PlaybackService.this) : Library.songs();
                final List<Track> in = new ArrayList<>();
                for (Track t : all) if (t.folder().equals(folder)) in.add(t);
                main.post(new Runnable() {
                    @Override public void run() { Log.i(TAG, "folder " + folder + ": " + in.size()); play(in, 0); }
                });
            }
        }, "library").start();
    }

    // ---- queue mechanics ----

    /** The index after i, or -1 at the end. A user's "next" ignores repeat-one. */
    private int following(int i, boolean byUser) {
        if (queue.isEmpty()) return -1;
        if (repeat == REPEAT_ONE && !byUser) return i;
        if (i + 1 < queue.size()) return i + 1;
        return repeat == REPEAT_OFF ? -1 : 0;
    }

    private void startAt(int i) {
        if (!requestFocus()) return;
        index = i;
        playing = true;
        final Track t = queue.get(i);
        final Track after = trackAt(following(i, false));
        lastPositionMs = 0;
        lastPositionAt = SystemClock.elapsedRealtime();
        engine.post(new Runnable() {
            @Override public void run() {
                Engine.setReplayGain(SoundSettings.gainFor(getApplicationContext(), t));
                String err = Engine.play(t.path);
                if (err != null) Log.w(TAG, "play " + t.path + ": " + err);
                SoundSettings.afterPlay(getApplicationContext(), t);
                queueOnEngine(after);
                schedulePoll();
            }
        });
        registerNoisy();
        publishTrack(t);
        changed();
    }

    private Track trackAt(int i) { return i >= 0 && i < queue.size() ? queue.get(i) : null; }

    /** After the queue order changed: tell the engine which song comes next. */
    private void requeueNext() {
        final Track after = trackAt(following(index, false));
        engine.post(new Runnable() {
            @Override public void run() { queueOnEngine(after); }
        });
    }

    /**
     * Engine thread. Gapless when the engine accepts the next file (same sample rate). Right
     * after a play() the engine may still be preparing and answer "not queued"; its later
     * next_ready event for this path is what counts.
     */
    private void queueOnEngine(Track after) {
        nextQueued = false;
        expectedNext = after != null ? after.path : null;
        if (after == null) return;
        Engine.setReplayGainNext(SoundSettings.gainFor(getApplicationContext(), after));
        String r = Engine.queueNext(after.path);
        nextQueued = r == null;
        if (!nextQueued) Log.i(TAG, "next not queued yet (" + r + "): " + after.path);
    }

    // ---- engine polling (engine thread) ----

    private final Runnable poll = new Runnable() {
        @Override public void run() {
            String ev;
            while ((ev = Engine.pollEvent()) != null) handle(ev);
            readPosition();
            schedulePoll();
        }
    };

    /** While playing: check again soon enough to catch the end of the song, at most once a second. */
    private void schedulePoll() {
        engine.removeCallbacks(poll);
        if (!playing) return;
        double[] p = Engine.progress();
        long wait = 1000;
        if (p != null && p[1] > 0) {
            long left = (long) ((p[1] - p[0]) * 1000);
            wait = Math.max(100, Math.min(1000, left + 50));
        }
        engine.postDelayed(poll, wait);
    }

    private void readPosition() {
        double[] p = Engine.progress();
        if (p != null) {
            lastPositionMs = (long) (p[0] * 1000);
            lastPositionAt = SystemClock.elapsedRealtime();
        }
    }

    private void handle(String ev) {
        Log.i(TAG, "event " + ev.replace('\t', ' '));
        String[] f = ev.split("\t", 2);
        if ("next_ready".equals(f[0])) {
            if (f.length > 1 && f[1].equals(expectedNext)) nextQueued = true;
        } else if ("ended".equals(f[0])) {
            final boolean continued = nextQueued;
            nextQueued = false;
            main.post(new Runnable() {
                @Override public void run() { onTrackEnded(continued); }
            });
        } else if ("error".equals(f[0])) {
            main.post(new Runnable() {
                @Override public void run() { next(); }
            });
        }
    }

    /** Main thread. continued: the engine already plays the next song (gapless). */
    private void onTrackEnded(boolean continued) {
        int n = following(index, false);
        if (continued && n >= 0) {
            index = n;
            lastPositionMs = 0;
            lastPositionAt = SystemClock.elapsedRealtime();
            publishTrack(queue.get(index));
            requeueNext();
            changed();
        } else if (n >= 0) {
            startAt(n);
        } else {
            playing = false;
            reportSongChange(null);
            index = 0;
            lastPositionMs = 0;
            unregisterNoisy();
            changed();
        }
    }

    // ---- session, notification, focus, unplug ----

    private void changed() {
        updateState();
        updateNotification();
        for (Listener l : listeners) l.onPlayerChanged();
    }

    // listening time of the current song, for history and scrobbling (pauses don't count)
    private Track eventTrack;
    private long listenedMs, listeningSince = -1;

    private void listenStart() { if (listeningSince < 0) listeningSince = SystemClock.elapsedRealtime(); }

    private void listenStop() {
        if (listeningSince >= 0) listenedMs += SystemClock.elapsedRealtime() - listeningSince;
        listeningSince = -1;
    }

    private void reportSongChange(Track next) {
        listenStop();
        if (eventTrack != null) PlayEvents.finished(this, eventTrack, listenedMs);
        eventTrack = next;
        listenedMs = 0;
        if (next != null) {
            PlayEvents.started(this, next);
            if (playing) listenStart();
        }
    }

    private void publishTrack(final Track t) {
        reportSongChange(t);
        session.setActive(true);
        session.setMetadata(metadata(t, null));
        new Thread(new Runnable() {
            @Override public void run() {
                final Bitmap art = Art.load(PlaybackService.this, t.albumId, 320);
                if (art == null) return;
                main.post(new Runnable() {
                    @Override public void run() {
                        if (t != current()) return;
                        session.setMetadata(metadata(t, art));
                        updateNotification();
                    }
                });
            }
        }, "art").start();
    }

    private Bitmap shownArt;

    private MediaMetadata metadata(Track t, Bitmap art) {
        shownArt = art;
        MediaMetadata.Builder b = new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, t.title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, t.artist)
                .putString(MediaMetadata.METADATA_KEY_ALBUM, t.album)
                .putLong(MediaMetadata.METADATA_KEY_DURATION, t.durationMs);
        if (art != null) b.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, art);
        return b.build();
    }

    private void updateState() {
        session.setPlaybackState(new PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE
                        | PlaybackState.ACTION_SKIP_TO_NEXT | PlaybackState.ACTION_SKIP_TO_PREVIOUS
                        | PlaybackState.ACTION_SEEK_TO | PlaybackState.ACTION_STOP)
                .setState(playing ? PlaybackState.STATE_PLAYING
                                : current() != null ? PlaybackState.STATE_PAUSED : PlaybackState.STATE_NONE,
                        positionMs(), playing ? 1f : 0f, SystemClock.elapsedRealtime())
                .build());
    }

    private void updateNotification() {
        Track t = current();
        if (t == null) return;
        Notification.Builder b = new Notification.Builder(this)
                .setSmallIcon(R.drawable.a_music)
                .setContentTitle(t.title)
                .setContentText(t.artist)
                .setLargeIcon(shownArt)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setShowWhen(false)
                .setContentIntent(session.getController().getSessionActivity())
                .addAction(R.drawable.ic_prev, getString(R.string.previous), action(ACTION_PREV, 1))
                .addAction(playing ? R.drawable.ic_pause : R.drawable.ic_play,
                        getString(playing ? R.string.pause : R.string.play), action(ACTION_TOGGLE, 2))
                .addAction(R.drawable.ic_next, getString(R.string.next), action(ACTION_NEXT, 3))
                .setStyle(new Notification.MediaStyle()
                        .setMediaSession(session.getSessionToken())
                        .setShowActionsInCompactView(0, 1, 2));
        Notification n = b.build();
        if (playing) {
            startForeground(1, n);
            foreground = true;
        } else {
            if (foreground) stopForeground(false);
            foreground = false;
            ((android.app.NotificationManager) getSystemService(NOTIFICATION_SERVICE)).notify(1, n);
        }
    }

    private PendingIntent action(String a, int code) {
        return PendingIntent.getService(this, code, new Intent(this, PlaybackService.class).setAction(a), 0);
    }

    private final AudioManager.OnAudioFocusChangeListener focus = new AudioManager.OnAudioFocusChangeListener() {
        @Override public void onAudioFocusChange(int change) {
            if (change == AudioManager.AUDIOFOCUS_LOSS) {
                pausedByFocus = false;
                pause();
            } else if (change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                pausedByFocus = playing;
                pause();
            } else if (change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) {
                engine.post(new Runnable() { @Override public void run() { Engine.setVolume(0.3f); } });
            } else if (change == AudioManager.AUDIOFOCUS_GAIN) {
                engine.post(new Runnable() { @Override public void run() { Engine.setVolume(1f); } });
                if (pausedByFocus) resume();
                pausedByFocus = false;
            }
        }
    };

    private boolean requestFocus() {
        return audio.requestAudioFocus(focus, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
                == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
    }

    /** Headphones pulled out: pause instead of blasting the speaker. */
    private final BroadcastReceiver noisy = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { pause(); }
    };

    private void registerNoisy() {
        if (noisyRegistered) return;
        registerReceiver(noisy, new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY));
        noisyRegistered = true;
    }

    private void unregisterNoisy() {
        if (!noisyRegistered) return;
        unregisterReceiver(noisy);
        noisyRegistered = false;
    }
}
