package org.bidhata.voice;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.media.MediaScannerConnection;
import android.os.BatteryManager;
import android.os.Environment;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.Process;
import android.os.SystemClock;
import android.util.Log;

import org.bidhata.voice.text.Book;
import org.bidhata.voice.text.Script;
import org.bidhata.voice.text.Splitter;
import org.bidhata.voice.text.TextNorm;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.Locale;

/**
 * Renders a book to Audiobooks/<title>/<NN chapter>.m4a. With the voice left on "by the book's
 * script" it uses the online voices while connected, chapter by chapter (a chapter started
 * offline stays offline, its file has one sample rate); a sentence the service does not answer
 * is read with the on-device voice. A voice picked by name is always the on-device one.
 *
 * Battery rules: works only while the charger is connected and the battery is below 45 °C, holds a
 * partial wake lock only while actually rendering, and steps aside while a reader is speaking.
 * The job is saved, so a stopped or killed render picks up where it was (finished chapters are
 * skipped; a half-done chapter is started again).
 */
public class AudiobookService extends Service {
    private static final String TAG = "BidhataVoice";
    static final String ACTION_START = "org.bidhata.voice.audiobook.START";
    static final String ACTION_RESUME = "org.bidhata.voice.audiobook.RESUME";
    static final String ACTION_CANCEL = "org.bidhata.voice.audiobook.CANCEL";
    static final String EXTRA_PATH = "path";
    static final String EXTRA_VOICE = "voice";

    private static final int NOTE_ID = 41;
    /** The finished/failed note has its own id, so removing the progress one cannot take it along. */
    private static final int NOTE_DONE_ID = 42;
    /** A piece takes well under a minute; the timeout only guards against a stuck render. */
    private static final long WAKE_MS = 10 * 60 * 1000L;
    private static final float HOT_C = 45f, COOL_C = 40f;
    /** Pause after each sentence; the voices leave little silence of their own. */
    private static final int SENTENCE_GAP_MS = 250;

    // --- status for AudiobookActivity (same process, main thread) ------------------------------

    interface Listener { void onStatus(String text, int percent, boolean running); }

    private static Listener sListener;
    private static String sText;
    private static int sPercent = -1;
    private static boolean sRunning;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    static void setListener(Listener l) {
        sListener = l;
        if (l != null) l.onStatus(sText, sPercent, sRunning);
    }

    private static void publish(final String text, final int pct, final boolean running) {
        MAIN.post(new Runnable() {
            @Override public void run() {
                sText = text;
                sPercent = pct;
                sRunning = running;
                if (sListener != null) sListener.onStatus(text, pct, running);
            }
        });
    }

    // --- the saved job -------------------------------------------------------------------------

    static boolean hasJob(Context c) { return jobs(c).getString(EXTRA_PATH, null) != null; }
    static String jobPath(Context c) { return jobs(c).getString(EXTRA_PATH, null); }
    static String jobVoice(Context c) { return jobs(c).getString(EXTRA_VOICE, ""); }

    private static SharedPreferences jobs(Context c) {
        return c.getApplicationContext().getSharedPreferences("audiobook", Context.MODE_PRIVATE);
    }

    private static void saveJob(Context c, String path, String voice) {
        jobs(c).edit().putString(EXTRA_PATH, path).putString(EXTRA_VOICE, voice == null ? "" : voice).apply();
        setReceiver(c, true);
    }

    private static void clearJob(Context c) {
        jobs(c).edit().clear().apply();
        setReceiver(c, false);
    }

    /** The charger/boot receiver only exists while there is a job to resume. */
    private static void setReceiver(Context c, boolean on) {
        c.getPackageManager().setComponentEnabledSetting(new ComponentName(c, AudiobookPowerReceiver.class),
                on ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED : PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.DONT_KILL_APP);
    }

    static void start(Context c, String path, String voice) {
        c.startService(new Intent(c, AudiobookService.class).setAction(ACTION_START)
                .putExtra(EXTRA_PATH, path).putExtra(EXTRA_VOICE, voice));
    }

    static void cancel(Context c) {
        c.startService(new Intent(c, AudiobookService.class).setAction(ACTION_CANCEL));
    }

    // --- service -------------------------------------------------------------------------------

    private final Object gate = new Object();
    private volatile boolean cancelled;
    /** Set when Start brought a new book while another was rendering. */
    private volatile boolean restart;
    private Thread worker;
    private PowerManager.WakeLock wakeLock;
    private Notification.Builder note;
    private long lastNote;
    private boolean foreground;

    private final BroadcastReceiver power = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            synchronized (gate) { gate.notifyAll(); }
        }
    };

    private static final class Cancelled extends Exception { }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    @Override
    public void onCreate() {
        super.onCreate();
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "BidhataVoice:audiobook");
        wakeLock.setReferenceCounted(false);
        IntentFilter f = new IntentFilter(Intent.ACTION_POWER_CONNECTED);
        f.addAction(Intent.ACTION_POWER_DISCONNECTED);
        registerReceiver(power, f);
    }

    @Override
    public void onDestroy() {
        cancelled = true;
        synchronized (gate) { gate.notifyAll(); }
        unregisterReceiver(power);
        wakeLock.release();
        super.onDestroy();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? ACTION_RESUME : intent.getAction();
        if (ACTION_CANCEL.equals(action)) {
            cancelled = true;
            clearJob(this);
            synchronized (gate) { gate.notifyAll(); }
            if (worker == null) stopSelf();
            publish(getString(R.string.ab_idle), -1, false);
            return START_NOT_STICKY;
        }
        if (ACTION_START.equals(action)) {
            if (worker != null) {
                // the new choice replaces the one being rendered
                restart = true;
                cancelled = true;
                synchronized (gate) { gate.notifyAll(); }
            }
            saveJob(this, intent.getStringExtra(EXTRA_PATH), intent.getStringExtra(EXTRA_VOICE));
        }
        if (!hasJob(this)) {
            if (worker == null) stopSelf();
            return START_NOT_STICKY;
        }
        if (worker == null) launch();
        return START_STICKY;
    }

    private void launch() {
        cancelled = false;
        restart = false;
        worker = new Thread(new Runnable() {
            @Override public void run() {
                Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
                work();
            }
        }, "audiobook");
        worker.start();
    }

    private void work() {
        Engine engine = Engine.get(this);
        engine.hold();
        boolean again = false;
        try {
            render(engine, jobPath(this), jobVoice(this));
            if (!cancelled) clearJob(this);
        } catch (Cancelled c) {
            // Start may have brought a new job while this one ran: run it next
            again = restart && hasJob(this);
        } catch (Throwable t) {
            Log.e(TAG, "audiobook failed", t);
            clearJob(this);
            done(getString(R.string.ab_failed, t.getMessage() == null ? t.toString() : t.getMessage()), null);
        } finally {
            wakeLock.release();
            engine.unhold();
            final boolean next = again;
            MAIN.post(new Runnable() {
                @Override public void run() {
                    worker = null;
                    if (next) { launch(); return; }
                    if (cancelled) {
                        stopForeground(true);
                        publish(getString(R.string.ab_idle), -1, false);
                    }
                    stopSelf();
                }
            });
        }
    }

    private void render(Engine engine, String path, String voiceId) throws Exception {
        File file = new File(path);
        progress(getString(R.string.ab_preparing, file.getName()), -1, true);
        Book book = Book.open(file);
        boolean auto = voiceId == null || voiceId.length() == 0;
        String lang = bookLang(book);
        Voice v = auto ? null : VoiceStore.byId(voiceId);
        if (v == null) v = VoiceStore.forLang(this, lang);
        if (v == null && !(auto && Prefs.online(this))) throw new IOException(getString(R.string.ab_no_voice));
        int sid = v == null ? 0 : Prefs.speaker(this, v);
        float speed = Prefs.rate(this) / 100f;
        Cloud cloud = Cloud.get(this);

        File dir = new File(Environment.getExternalStorageDirectory(), "Audiobooks/" + safe(book.title, 100));
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("cannot create " + dir);
        int n = book.chapters.size();
        boolean wavOnly = false;
        for (int i = 0; i < n; i++) {
            Book.Chapter ch = book.chapters.get(i);
            String base = String.format(Locale.US, n > 99 ? "%03d" : "%02d", i + 1) + " " + safe(ch.title, 80);
            if (new File(dir, base + ".m4a").exists() || new File(dir, base + ".wav").exists()) continue;
            String label = getString(R.string.ab_chapter, book.title, i + 1, n);
            boolean online = auto && cloud.usable();
            if (!online && v == null) {
                // online only, and no network right now: wait for it
                waitNetwork(engine, cloud);
                i--;
                continue;
            }
            List<Planner.Piece> pieces = online ? Planner.planOnline(this, ch.text, lang, null) : null;
            List<String> offline = online ? null : Splitter.chunks(TextNorm.prepare(ch.text, v.lang), false);
            int count = online ? pieces.size() : offline.size();
            int rate = online ? Cloud.RATE : v.sampleRate;

            File out = null;
            PcmSink sink = null;
            if (!wavOnly) {
                out = new File(dir, base + ".m4a.part");
                try {
                    sink = new PcmSink.Aac(out, rate);
                } catch (IOException e) {
                    Log.w(TAG, "no AAC encoder, writing WAV", e);
                    out.delete();
                    wavOnly = true;
                }
            }
            if (sink == null) {
                out = new File(dir, base + ".wav.part");
                sink = new PcmSink.Wav(out, rate);
            }
            boolean ok = false;
            try {
                short[] gap = new short[rate * SENTENCE_GAP_MS / 1000];
                for (int k = 0; k < count; k++) {
                    String piece;
                    if (online) {
                        Planner.Piece p = pieces.get(k);
                        piece = p.text;
                        sink.write(renderOnline(engine, cloud, p, speed));
                    } else {
                        piece = offline.get(k);
                        sink.write(renderPiece(engine, v, sid, speed, piece));
                    }
                    if (endsSentence(piece)) sink.write(gap);
                    progress(label, (int) ((i * 100L + k * 100L / count) / n), true);
                }
                sink.finish();
                ok = true;
            } finally {
                if (!ok) { sink.abort(); out.delete(); }
            }
            String name = out.getName();
            File done = new File(dir, name.substring(0, name.length() - ".part".length()));
            if (!out.renameTo(done)) throw new IOException("cannot rename " + out);
            MediaScannerConnection.scanFile(this, new String[] {done.getAbsolutePath()}, null, null);
        }
        done(getString(R.string.ab_done, book.title), getString(R.string.ab_done_text, n));
    }

    /** One piece, waiting out unplugged, hot and reader-busy spells; a reader interrupts it. */
    private short[] renderPiece(final Engine engine, Voice v, int sid, float speed, String text) throws Exception {
        Engine.Stop stop = new Engine.Stop() {
            @Override public boolean stopped() { return cancelled || engine.liveNow(); }
        };
        while (true) {
            waitReady(engine);
            if (!engine.isLoaded(v.id)) progress(getString(R.string.ab_wait_voice), -1, true);
            if (engine.await(v, stop) == null) { check(); continue; }
            try {
                short[] pcm = engine.generate(v, sid, speed, text, stop);
                if (pcm != null) return pcm;
            } catch (Engine.NotLoadedException ignored) {
                // unloaded in between (a reader switched voices): wait for it again
            }
            check();
        }
    }

    /**
     * One online piece at 24 kHz. If the service fails, this piece (and, while the cloud is
     * down, the following ones) is read with the on-device voice of its language; with none
     * installed it waits for the network.
     */
    private short[] renderOnline(final Engine engine, Cloud cloud, Planner.Piece p, float speed) throws Exception {
        Engine.Stop stop = new Engine.Stop() {
            @Override public boolean stopped() { return cancelled || engine.liveNow(); }
        };
        while (true) {
            waitReady(engine);
            if (cloud.usable()) {                      // also honours the switch mid-chapter
                short[] pcm = cloud.speakAll(p.cloud, Math.round((speed - 1f) * 100), p.text, stop);
                if (pcm != null) return pcm;
                check();
                if (engine.liveNow()) continue;        // a reader took over: this piece again later
            }
            List<Planner.Piece> off = Planner.offlineFor(this, p);
            if (off.isEmpty()) { waitNetwork(engine, cloud); continue; }
            Pcm.Builder all = new Pcm.Builder();
            for (Planner.Piece o : off) {
                short[] pcm = renderPiece(engine, o.voice, o.sid, speed, o.text);
                all.add(Pcm.resample(pcm, o.voice.sampleRate, Cloud.RATE));
            }
            return all.build();
        }
    }

    /** Waits (cancellably, and like waitReady for the charger) until the online voices work again. */
    private void waitNetwork(Engine engine, Cloud cloud) throws Cancelled, InterruptedException {
        while (true) {
            waitReady(engine);
            if (cloud.usable()) return;
            progress(getString(R.string.ab_wait_network), -1, true);
            synchronized (gate) { gate.wait(30000); }
        }
    }

    private void check() throws Cancelled {
        if (cancelled) throw new Cancelled();
    }

    private boolean hot;

    /** Blocks until charging, cool and no reader is speaking; holds the wake lock only after that. */
    private void waitReady(Engine engine) throws Cancelled, InterruptedException {
        while (true) {
            check();
            Intent bat = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            boolean plugged = bat != null && bat.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0;
            float temp = bat == null ? 0 : bat.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10f;
            hot = hot ? temp > COOL_C : temp >= HOT_C;
            String why = null;
            long wait = 0;
            if (!plugged) { why = getString(R.string.ab_wait_charger); wait = 30 * 60 * 1000L; }
            else if (hot) { why = getString(R.string.ab_wait_hot); wait = 60 * 1000L; }
            else if (engine.liveWithin(20000)) { why = getString(R.string.ab_wait_reader); wait = 3000; }
            // asleep only while unplugged (the charger broadcast wakes us); awake through the
            // short thermal and reader pauses, or their timed waits might never end
            if (plugged) wakeLock.acquire(WAKE_MS);   // renewed before every piece
            else wakeLock.release();
            if (why == null) return;
            progress(why, -1, true);
            // the charger broadcast wakes us; the timeout only covers a missed broadcast
            synchronized (gate) { gate.wait(wait); }
        }
    }

    private static boolean endsSentence(String s) {
        char c = s.charAt(s.length() - 1);
        return c == '.' || c == '!' || c == '?' || c == '।' || c == '॥' || c == '"' || c == '”';
    }

    /** The language most of the book is written in (first 20,000 characters). */
    private static String bookLang(Book b) {
        StringBuilder sb = new StringBuilder();
        for (Book.Chapter c : b.chapters) {
            sb.append(c.text, 0, Math.min(c.text.length(), 20000 - sb.length()));
            if (sb.length() >= 20000) break;
        }
        String l = Script.dominant(sb);
        return l == null ? Script.ENG : l;
    }

    static String safe(String s, int max) {
        String t = s.replaceAll("[\\\\/:*?\"<>|\\x00-\\x1F]", " ").replaceAll("\\s+", " ").trim();
        while (t.startsWith(".")) t = t.substring(1);
        if (t.length() > max) t = t.substring(0, max).trim();
        return t.length() == 0 ? "Book" : t;
    }

    // --- notification --------------------------------------------------------------------------

    private void progress(String text, int pct, boolean ongoing) {
        publish(text, pct, true);
        long now = SystemClock.elapsedRealtime();
        if (foreground && now - lastNote < 2000) return;   // the notification shade is not free
        lastNote = now;
        if (note == null) {
            PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, AudiobookActivity.class),
                    PendingIntent.FLAG_UPDATE_CURRENT);
            PendingIntent stop = PendingIntent.getService(this, 1,
                    new Intent(this, AudiobookService.class).setAction(ACTION_CANCEL), PendingIntent.FLAG_UPDATE_CURRENT);
            note = new Notification.Builder(this)
                    .setSmallIcon(R.drawable.ic_voice)
                    .setContentTitle(getString(R.string.ab_channel))
                    .setContentIntent(open)
                    .setOnlyAlertOnce(true)
                    .setShowWhen(false)
                    .setCategory(Notification.CATEGORY_PROGRESS)
                    .addAction(R.drawable.ic_close, getString(R.string.cancel), stop);
        }
        note.setContentText(text).setOngoing(ongoing).setProgress(100, Math.max(0, pct), pct < 0);
        if (!foreground) {
            startForeground(NOTE_ID, note.build());
            foreground = true;
        } else {
            ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).notify(NOTE_ID, note.build());
        }
    }

    /** Leaves a plain, dismissable notification behind. */
    private void done(String title, String text) {
        publish(title, -1, false);
        if (foreground) { stopForeground(true); foreground = false; }
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, AudiobookActivity.class),
                PendingIntent.FLAG_UPDATE_CURRENT);
        Notification n = new Notification.Builder(this)
                .setSmallIcon(R.drawable.ic_voice)
                .setContentTitle(title)
                .setContentText(text)
                .setContentIntent(open)
                .setAutoCancel(true)
                .build();
        ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).notify(NOTE_DONE_ID, n);
    }
}
