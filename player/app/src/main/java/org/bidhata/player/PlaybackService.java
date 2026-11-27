package org.bidhata.player;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.KeyEvent;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
    /** "Open with" from a file manager: data = the file; the rest of its folder becomes the queue */
    static final String ACTION_OPEN = "org.bidhata.player.OPEN";

    static final int REPEAT_OFF = 0, REPEAT_ALL = 1, REPEAT_ONE = 2;
    /** by album: each album's songs stay together and in order, the albums are shuffled */
    static final int SHUFFLE_OFF = 0, SHUFFLE_SONGS = 1, SHUFFLE_ALBUMS = 2;

    static final String K_REPEAT = "queue.repeat", K_SHUFFLE = "queue.shuffle",
            K_SHUFFLE_LAST = "queue.shuffle_last", K_STOP_AFTER = "queue.stop_after",
            K_TAP_SINGLE = "queue.tap_single";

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
    /** the order before shuffling (the same Track objects), or null when not shuffled */
    private List<Track> unshuffled;
    private int index = -1;
    private int repeat = REPEAT_OFF;
    private int shuffle = SHUFFLE_OFF;
    private boolean stopAfter;
    /** false until a song of the queue has been handed to the engine (after a restore, after the end) */
    private boolean engineLoaded;
    /** the following song last sent to the engine for gapless playback */
    private Track requestedNext;
    private boolean restoring;
    private String pendingAction;
    private int errorsInARow;
    // read by the engine thread too
    private volatile boolean playing;
    private boolean pausedByFocus;

    // engine-thread state
    private boolean nextQueued;
    private long engineStartedAt;
    private Track engineNext;
    private String enginePath;
    private long positionSavedAt;
    private volatile long lastPositionMs;
    private volatile long lastPositionAt;

    private MediaSession session;
    private AudioManager audio;
    private AudioRoutes routes;
    private boolean noisyRegistered;
    private boolean foreground;

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        audio = (AudioManager) getSystemService(AUDIO_SERVICE);
        SharedPreferences p = Prefs.get(this);
        repeat = p.getInt(K_REPEAT, REPEAT_OFF);
        shuffle = p.getInt(K_SHUFFLE, SHUFFLE_OFF);
        stopAfter = p.getBoolean(K_STOP_AFTER, false);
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
            @Override public boolean onMediaButtonEvent(Intent i) {
                return headsetButton(i) || super.onMediaButtonEvent(i);
            }
        });
        Intent open = getPackageManager().getLaunchIntentForPackage(getPackageName());
        if (open != null) session.setSessionActivity(PendingIntent.getActivity(this, 0, open, 0));
        routes = new AudioRoutes(this);
        routes.register();
        restore();
        // screens that opened before the service existed: refresh them now
        for (Listener l : listeners) l.onPlayerChanged();
    }

    @Override
    public int onStartCommand(Intent i, int flags, int startId) {
        String a = i != null ? i.getAction() : null;
        // a tap on the notification left by a process the system killed starts us here: the queue
        // is still being read back, so hold the button until it is
        if (restoring && (ACTION_TOGGLE.equals(a) || ACTION_NEXT.equals(a) || ACTION_PREV.equals(a))) {
            pendingAction = a;
            return START_NOT_STICKY;
        }
        if (ACTION_TOGGLE.equals(a)) toggle();
        else if (ACTION_NEXT.equals(a)) next();
        else if (ACTION_PREV.equals(a)) previous();
        else if (ACTION_PLAY_FOLDER.equals(a)) playFolder(i.getStringExtra("folder"));
        else if (ACTION_OPEN.equals(a)) openFile(i.getData(), i.getType());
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
        savePosition();
        reportSongChange(null);
        instance = null;
        routes.unregister();
        unregisterNoisy();
        main.removeCallbacks(clicksDone);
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
    boolean isShuffled() { return shuffle != SHUFFLE_OFF; }
    int shuffleMode() { return shuffle; }
    boolean stopsAfterCurrent() { return stopAfter; }
    List<Track> queue() { return Collections.unmodifiableList(queue); }
    int index() { return index; }
    Track current() { return index >= 0 && index < queue.size() ? queue.get(index) : null; }

    /** Current position, extrapolated between engine reports (no engine call per frame). */
    long positionMs() {
        if (!playing) return lastPositionMs;
        return lastPositionMs + (SystemClock.elapsedRealtime() - lastPositionAt);
    }

    // ---- commands (main thread) ----

    /** Play these songs from start (Play buttons, playlists). Follows the shuffle mode. */
    void play(List<Track> tracks, int start) {
        if (tracks.isEmpty()) return;
        queue.clear();
        queue.addAll(Tracks.distinct(tracks));
        unshuffled = null;
        int s = Math.max(0, Math.min(start, queue.size() - 1));
        if (shuffle != SHUFFLE_OFF) s = shuffleQueue(s);
        saveQueue();
        startAt(s);
    }

    /**
     * A tap on a song row: the whole list from that song, or only that song, as chosen in
     * Playback settings.
     */
    void playTapped(List<Track> list, int pos) {
        if (pos < 0 || pos >= list.size()) return;
        if (Prefs.get(this).getBoolean(K_TAP_SINGLE, false)) play(Collections.singletonList(list.get(pos)), 0);
        else play(list, pos);
    }

    void toggle() {
        if (playing) pause(); else resume();
    }

    void pause() {
        routes.forget();
        if (!playing) return;
        playing = false;
        listenStop();
        engine.post(new Runnable() {
            @Override public void run() {
                Engine.pause();
                readPosition();
                main.post(savePositionNow);
            }
        });
        unregisterNoisy();
        changed();
    }

    void resume() {
        routes.forget();
        if (current() == null || playing) return;
        if (!engineLoaded) {
            // restored or finished queue: load the song, then carry on where it was
            startAt(index, lastPositionMs);
            return;
        }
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
        if (positionMs() > 3000 || queue.isEmpty()) seekTo(0);
        else if (index > 0) startAt(index - 1);
        else if (repeat == REPEAT_ALL) startAt(queue.size() - 1);
        else seekTo(0);
    }

    void seekTo(final long ms) {
        lastPositionMs = ms;
        lastPositionAt = SystemClock.elapsedRealtime();
        if (engineLoaded) {
            engine.post(new Runnable() {
                @Override public void run() { Engine.seek(ms / 1000.0); }
            });
        }
        changed();
    }

    void cycleRepeat() { setRepeatMode((repeat + 1) % 3); }

    void setRepeatMode(int mode) {
        repeat = mode;
        Prefs.get(this).edit().putInt(K_REPEAT, mode).apply();
        requeueNext();
        changed();
    }

    /** Stop when the current song ends (once: it switches itself off). */
    void setStopAfterCurrent(boolean on) {
        stopAfter = on;
        Prefs.get(this).edit().putBoolean(K_STOP_AFTER, on).apply();
        requeueNext();
        changed();
    }

    /** Off, or back to the shuffle mode used last. */
    void toggleShuffle() {
        setShuffleMode(shuffle != SHUFFLE_OFF ? SHUFFLE_OFF : Prefs.get(this).getInt(K_SHUFFLE_LAST, SHUFFLE_SONGS));
    }

    void setShuffleMode(int mode) {
        if (mode == shuffle) return;
        shuffle = mode;
        SharedPreferences.Editor e = Prefs.get(this).edit().putInt(K_SHUFFLE, mode);
        if (mode != SHUFFLE_OFF) e.putInt(K_SHUFFLE_LAST, mode);
        e.apply();
        if (!queue.isEmpty()) {
            Track cur = current();
            if (unshuffled != null) {
                queue.clear();
                queue.addAll(unshuffled);
                unshuffled = null;
                index = Math.max(0, indexOf(queue, cur));
            }
            if (mode != SHUFFLE_OFF) index = shuffleQueue(index);
            queueEdited();
            return;
        }
        changed();
    }

    /** Play a song that is already in the queue. */
    void jumpTo(int i) {
        if (i >= 0 && i < queue.size()) startAt(i);
    }

    // ---- queue editing (main thread) ----

    /** Right after the current song. Starts playing when the queue is empty. */
    void playNext(List<Track> tracks) {
        if (tracks.isEmpty()) return;
        if (queue.isEmpty()) {
            play(tracks, 0);
            return;
        }
        List<Track> add = copies(tracks);
        queue.addAll(index + 1, add);
        if (unshuffled != null) unshuffled.addAll(indexOf(unshuffled, current()) + 1, add);
        queueEdited();
    }

    /** At the end of the queue. Starts playing when the queue is empty. */
    void addToQueue(List<Track> tracks) {
        if (tracks.isEmpty()) return;
        if (queue.isEmpty()) {
            play(tracks, 0);
            return;
        }
        List<Track> add = copies(tracks);
        queue.addAll(add);
        if (unshuffled != null) unshuffled.addAll(add);
        queueEdited();
    }

    void remove(int i) {
        if (i < 0 || i >= queue.size()) return;
        Track gone = queue.remove(i);
        if (unshuffled != null) {
            int u = indexOf(unshuffled, gone);
            if (u >= 0) unshuffled.remove(u);
        }
        if (queue.isEmpty()) {
            clearAll();
            return;
        }
        if (i < index) {
            index--;
        } else if (i == index) {
            // the current song went: the one that took its place is next in line
            boolean wasLast = i >= queue.size();
            index = wasLast ? 0 : i;
            if (playing && !wasLast) {
                saveQueue();
                startAt(index);
                return;
            }
            unload();
            session.setMetadata(metadata(current(), null));
        }
        queueEdited();
    }

    /** Move one entry (up/down buttons). */
    void move(int from, int to) {
        if (from < 0 || from >= queue.size() || to < 0 || to >= queue.size() || from == to) return;
        queue.add(to, queue.remove(from));
        if (index == from) index = to;
        else if (from < index && to >= index) index--;
        else if (from > index && to <= index) index++;
        queueEdited();
    }

    /** Remove everything after the current song. */
    void clearUpcoming() {
        if (index < 0 || index + 1 >= queue.size()) return;
        List<Track> upcoming = queue.subList(index + 1, queue.size());
        if (unshuffled != null) {
            for (Track t : upcoming) {
                int u = indexOf(unshuffled, t);
                if (u >= 0) unshuffled.remove(u);
            }
        }
        upcoming.clear();
        queueEdited();
    }

    /** Stop and forget the song in the engine; Play loads it again. */
    private void unload() {
        if (playing) {
            playing = false;
            reportSongChange(null);
            unregisterNoisy();
        }
        engineLoaded = false;
        requestedNext = null;
        lastPositionMs = 0;
        engine.post(new Runnable() {
            @Override public void run() { Engine.stop(); enginePath = null; engineNext = null; nextQueued = false; }
        });
    }

    private void clearAll() {
        unload();
        reportSongChange(null);
        queue.clear();
        unshuffled = null;
        index = -1;
        if (foreground) stopForeground(true);
        foreground = false;
        ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).cancel(1);
        session.setActive(false);
        saveQueue();
        savePosition();
        changed();
    }

    private void queueEdited() {
        saveQueue();
        savePosition();
        requeueNext();
        changed();
    }

    private static List<Track> copies(List<Track> in) {
        List<Track> out = new ArrayList<>(in.size());
        for (Track t : in) out.add(Tracks.copy(t));
        return out;
    }

    private static int indexOf(List<Track> l, Track t) {
        for (int i = 0; i < l.size(); i++) if (l.get(i) == t) return i;
        return -1;
    }

    // ---- shuffle ----

    /** Shuffles the queue around the song at cur, which stays current; returns its new index. */
    private int shuffleQueue(int cur) {
        Track now = queue.get(cur);
        unshuffled = new ArrayList<>(queue);
        Random rnd = new Random();
        if (shuffle == SHUFFLE_ALBUMS) {
            Map<String, List<Track>> groups = new LinkedHashMap<>();
            for (Track t : queue) {
                String key = groupKey(t);
                List<Track> g = groups.get(key);
                if (g == null) groups.put(key, g = new ArrayList<>());
                g.add(t);
            }
            // inside an album: file order (01 ..., 02 ...); CUE tracks share a path and keep theirs
            Comparator<Track> byPath = (a, b) -> a.path.compareTo(b.path);
            for (List<Track> g : groups.values()) Collections.sort(g, byPath);
            List<Track> first = groups.remove(groupKey(now));
            List<List<Track>> rest = new ArrayList<>(groups.values());
            Collections.shuffle(rest, rnd);
            queue.clear();
            queue.addAll(first);
            for (List<Track> g : rest) queue.addAll(g);
            return indexOf(queue, now);
        }
        queue.remove(cur);
        Collections.shuffle(queue, rnd);
        queue.add(0, now);
        return 0;
    }

    /** The album a song belongs to (compilations stay whole); untagged files go by folder. */
    private static String groupKey(Track t) {
        if (t.albumId > 0) return "id:" + t.albumId;
        return t.album.isEmpty() ? "f:" + t.folder() : "a:" + t.album + "\u0000" + t.folder();
    }

    // ---- other ways in ----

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

    /** A file opened from a file manager: play it, with the rest of its folder as the queue. */
    private void openFile(final Uri uri, final String type) {
        if (uri == null) return;
        new Thread(new Runnable() {
            @Override public void run() {
                final OpenWith.Result r = OpenWith.resolve(PlaybackService.this, uri, type);
                main.post(new Runnable() {
                    @Override public void run() {
                        if (r == null || r.tracks.isEmpty()) {
                            Toast.makeText(PlaybackService.this, R.string.queue_cannot_open, Toast.LENGTH_SHORT).show();
                            return;
                        }
                        play(r.tracks, r.start);
                        startActivity(new Intent(PlaybackService.this, NowPlayingActivity.class)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    }
                });
            }
        }, "open").start();
    }

    // ---- queue mechanics ----

    /** The index after i, or -1 at the end. A user's "next" ignores repeat-one and stop-after. */
    private int following(int i, boolean byUser) {
        if (queue.isEmpty()) return -1;
        if (!byUser && stopAfter) return -1;
        if (repeat == REPEAT_ONE && !byUser) return i;
        if (i + 1 < queue.size()) return i + 1;
        return repeat == REPEAT_OFF ? -1 : 0;
    }

    private void startAt(int i) { startAt(i, 0); }

    private void startAt(int i, final long fromMs) {
        if (!requestFocus()) return;
        index = i;
        playing = true;
        engineLoaded = true;
        final Track t = queue.get(i);
        final Track after = trackAt(following(i, false));
        requestedNext = after;
        lastPositionMs = fromMs;
        lastPositionAt = SystemClock.elapsedRealtime();
        engine.post(new Runnable() {
            @Override public void run() {
                Engine.setReplayGain(SoundSettings.gainFor(getApplicationContext(), t));
                Cue.Range r = Cue.range(t);
                // events still queued from the song being replaced must not act on the new one
                while (Engine.pollEvent() != null) { }
                engineStartedAt = SystemClock.elapsedRealtime();
                String err = r != null ? Engine.playRange(t.path, r.startSec, r.endSec) : Engine.play(t.path);
                if (err != null) {
                    Log.w(TAG, "play " + t.path + ": " + err);
                    enginePath = null;
                    main.post(new Runnable() { @Override public void run() { playFailed(); } });
                    return;
                }
                enginePath = t.path;
                if (fromMs > 0) Engine.seek(fromMs / 1000.0);
                // the engine rebuilds its output for a new sample rate and forgets DSP: put it back
                SoundSettings.afterPlay(getApplicationContext(), t);
                queueOnEngine(after);
                schedulePoll();
            }
        });
        registerNoisy();
        publishTrack(t);
        savePosition();
        changed();
    }

    /** A song could not be played: try the next, but give up once every song has failed. */
    private void playFailed() {
        int n = following(index, true);
        if (++errorsInARow >= queue.size() || n < 0) {
            errorsInARow = 0;
            unload();
            changed();
            return;
        }
        startAt(n);
    }

    private Track trackAt(int i) { return i >= 0 && i < queue.size() ? queue.get(i) : null; }

    /** After the queue order or a mode changed: tell the engine which song comes next. */
    private void requeueNext() {
        if (!engineLoaded) return;
        final Track after = trackAt(following(index, false));
        if (after == requestedNext) return;
        requestedNext = after;
        engine.post(new Runnable() {
            @Override public void run() { queueOnEngine(after); }
        });
    }

    /**
     * Engine thread. Gapless when the engine accepts the next file (same sample rate). Right
     * after a play() the engine may still be preparing and answer "not queued"; its later
     * next_ready event for this path is what counts. The engine cannot drop a queued song, so
     * when nothing should follow any more, handle() stops it as the current song ends.
     */
    private void queueOnEngine(Track after) {
        nextQueued = false;
        engineNext = after;
        if (after == null) return;
        Engine.setReplayGainNext(SoundSettings.gainFor(getApplicationContext(), after));
        Cue.Range r = Cue.range(after);
        String res = r != null ? Engine.queueNextRange(after.path, r.startSec, r.endSec) : Engine.queueNext(after.path);
        nextQueued = res == null;
        if (!nextQueued) Log.i(TAG, "next not queued yet (" + res + "): " + after.path);
    }

    // ---- engine polling (engine thread) ----

    private final Runnable poll = new Runnable() {
        @Override public void run() {
            String ev;
            while ((ev = Engine.pollEvent()) != null) handle(ev);
            readPosition();
            // remember the position now and then, riding on this poll (no wake-ups of its own)
            long now = SystemClock.elapsedRealtime();
            if (now - positionSavedAt >= 60000) {
                positionSavedAt = now;
                main.post(savePositionNow);
            }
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
            if (f.length > 1 && engineNext != null && f[1].equals(engineNext.path)) nextQueued = true;
        } else if ("ended".equals(f[0])) {
            // a late event for a song we already replaced (CUE tracks of one sheet share a path,
            // so also ignore an "ended" that arrives right after a fresh start)
            if (f.length > 1 && enginePath != null && !f[1].equals(enginePath)) return;
            if (SystemClock.elapsedRealtime() - engineStartedAt < 400) return;
            final Track went = nextQueued ? engineNext : null;
            nextQueued = false;
            engineNext = null;
            if (went != null) {
                enginePath = went.path;
            } else {
                // a song queued earlier may have started although it no longer belongs next
                Engine.stop();
                enginePath = null;
            }
            main.post(new Runnable() {
                @Override public void run() { onTrackEnded(went); }
            });
        } else if ("error".equals(f[0])) {
            // a next song that cannot be decoded is no reason to skip the one playing
            if (f.length > 1 && f[1].startsWith("Failed to decode next track")) {
                nextQueued = false;
                return;
            }
            main.post(new Runnable() {
                @Override public void run() { if (playing) playFailed(); }
            });
        }
    }

    /** Main thread. went: the song the engine moved on to by itself (gapless), or null. */
    private void onTrackEnded(Track went) {
        // stopped or cleared meanwhile: nothing should start
        if (!engineLoaded || queue.isEmpty()) return;
        errorsInARow = 0;
        int n = following(index, false);
        if (went != null) {
            int at = n >= 0 && queue.get(n) == went ? n : indexOf(queue, went);
            if (at >= 0 && !stopAfter) {
                index = at;
                lastPositionMs = 0;
                lastPositionAt = SystemClock.elapsedRealtime();
                requestedNext = null;
                publishTrack(queue.get(index));
                requeueNext();
                savePosition();
                changed();
                return;
            }
            // the queue changed after the engine took its next song: play what the queue says
            if (n >= 0) {
                startAt(n);
                return;
            }
        } else if (n >= 0) {
            startAt(n);
            return;
        }
        // stop: the end of the queue, or "stop after this song"
        boolean afterThis = stopAfter;
        unload();
        if (afterThis) {
            stopAfter = false;
            Prefs.get(this).edit().putBoolean(K_STOP_AFTER, false).apply();
        }
        int then = afterThis ? following(index, false) : -1;
        index = then >= 0 ? then : 0;
        if (current() != null) session.setMetadata(metadata(current(), null));
        savePosition();
        changed();
    }

    // ---- remembering the queue ----

    private void saveQueue() { QueueStore.save(this, queue, unshuffled); }

    private void savePosition() {
        if (restoring) return;
        QueueStore.savePosition(this, index, positionMs());
    }

    private final Runnable savePositionNow = new Runnable() {
        @Override public void run() { savePosition(); }
    };

    /** Bring back the last queue, paused where it was. Nothing reaches the engine until Play. */
    private void restore() {
        restoring = true;
        new Thread(new Runnable() {
            @Override public void run() {
                final QueueStore.Saved s = QueueStore.load(getApplicationContext());
                main.post(new Runnable() {
                    @Override public void run() {
                        restoring = false;
                        final String held = pendingAction;
                        pendingAction = null;
                        if (s == null || !queue.isEmpty() || instance != PlaybackService.this) return;
                        queue.addAll(s.queue);
                        unshuffled = shuffle == SHUFFLE_OFF ? null
                                : s.unshuffled != null ? s.unshuffled : new ArrayList<>(queue);
                        index = s.index;
                        lastPositionMs = s.positionMs;
                        engineLoaded = false;
                        // the headset button can start it again; no notification until it plays
                        session.setMetadata(metadata(current(), null));
                        session.setActive(true);
                        updateState();
                        for (Listener l : listeners) l.onPlayerChanged();
                        if (ACTION_TOGGLE.equals(held)) toggle();
                        else if (ACTION_NEXT.equals(held)) next();
                        else if (ACTION_PREV.equals(held)) previous();
                    }
                });
            }
        }, "queue-restore").start();
    }

    // ---- headset button: press once play/pause, twice next, three times previous; hold next ----

    private int clicks;
    private boolean held;

    private boolean headsetButton(Intent i) {
        KeyEvent e = i.getParcelableExtra(Intent.EXTRA_KEY_EVENT);
        if (e == null) return false;
        int k = e.getKeyCode();
        if (k != KeyEvent.KEYCODE_HEADSETHOOK && k != KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) return false;
        if (e.getAction() == KeyEvent.ACTION_DOWN) {
            if (e.getRepeatCount() == 0) {
                held = false;
                clicks++;
                main.removeCallbacks(clicksDone);
            } else if (!held && (e.isLongPress() || e.getRepeatCount() >= 3)) {
                held = true;
                clicks = 0;
                next();
            }
        } else if (e.getAction() == KeyEvent.ACTION_UP && !held) {
            // wait a moment for a second or third press
            main.removeCallbacks(clicksDone);
            main.postDelayed(clicksDone, 350);
        }
        return true;
    }

    private final Runnable clicksDone = new Runnable() {
        @Override public void run() {
            int n = clicks;
            clicks = 0;
            if (n == 1) toggle();
            else if (n == 2) next();
            else if (n >= 3) previous();
        }
    };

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
        // a restored queue shows no notification until it plays
        if (!playing && !foreground && !engineLoaded) return;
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
            ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).notify(1, n);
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

    /** Headphones pulled out: pause instead of blasting the speaker. AudioRoutes learns why next. */
    private final BroadcastReceiver noisy = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            boolean was = playing;
            pause();
            if (was) routes.pausedByNoisy();
        }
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
