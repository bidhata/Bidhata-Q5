package org.bidhata.launcher;

import android.content.Context;
import android.media.MediaScannerConnection;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.StatFs;
import android.text.format.Formatter;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The SD card page's slow work, one job at a time on one background thread.
 *
 * Lives in the (persistent) launcher process rather than the page, so a check or format keeps
 * going and is reported when the page comes back. Those hold a wake lock while they run. The
 * page's own jobs (speed test, junk search and delete, file count) stop when the page is left.
 */
final class SdJobs {

    private static final String TAG = "BidhataSd";
    static final String SPEED_DIR = ".bidhata_speedtest";

    enum Kind {
        CHECK(true), FORMAT(true), EJECT(true), MOUNT(true), SPEED(false), SCAN(false), CLEAN(false), COUNT(false);
        /** vold operations: must finish, keep the CPU awake. */
        final boolean volume;
        Kind(boolean v) { volume = v; }
    }

    interface Listener {
        void onProgress(Kind k, String text, int percent);  // percent -1: no figure
        void onDone(Kind k, Result r);
    }

    static final class Result {
        final String title, text;
        final Junk junk;        // SCAN
        final long files;       // COUNT: entries found, -1 if unknown
        final boolean more;     // COUNT: stopped counting at the cap
        final boolean ok;
        Result(boolean ok, String title, String text) { this(ok, title, text, null, -1, false); }
        Result(boolean ok, String title, String text, Junk junk, long files, boolean more) {
            this.ok = ok; this.title = title; this.text = text; this.junk = junk; this.files = files; this.more = more;
        }
    }

    // junk categories, in the order they are shown
    static final int THUMBS_DB = 0, DS_STORE = 1, APPLE_DOUBLE = 2, DESKTOP_INI = 3, THUMB_DIR = 4,
            LOST = 5, EMPTY_DIR = 6, CATS = 7;

    static final class Item {
        final File f; final int cat; final long size;
        Item(File f, int cat, long size) { this.f = f; this.cat = cat; this.size = size; }
    }

    static final class Junk {
        final List<Item> items = new ArrayList<>();
        final int[] count = new int[CATS];
        final long[] bytes = new long[CATS];
        long total;
        String cardId, internal, visible;
        void add(Item i) { items.add(i); count[i.cat]++; bytes[i.cat] += i.size; total += i.size; }
    }

    private static final class Cancelled extends Exception { }

    private interface Body { Result run() throws Exception; }

    private static SdJobs sInstance;

    static synchronized SdJobs get(Context c) {
        if (sInstance == null) sInstance = new SdJobs(c.getApplicationContext());
        return sInstance;
    }

    private final Context app;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService exec = Executors.newSingleThreadExecutor();
    private final PowerManager.WakeLock wake;
    private volatile boolean cancel;

    // main thread only
    private Kind running;
    private String progText;
    private int progPct = -1;
    private Kind doneKind;
    private Result doneUnseen;
    private Listener listener;

    private SdJobs(Context app) {
        this.app = app;
        wake = ((PowerManager) app.getSystemService(Context.POWER_SERVICE))
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Bidhata:sdcard");
        wake.setReferenceCounted(false);
    }

    Kind running() { return running; }

    /** The page attaches on resume: it gets the current progress, or a result it missed. */
    void setListener(Listener l) {
        listener = l;
        if (l == null) return;
        if (running != null) l.onProgress(running, progText, progPct);
        else if (doneUnseen != null) {
            Result r = doneUnseen;
            doneUnseen = null;
            l.onDone(doneKind, r);
        }
    }

    /** The page is gone from the screen: stop whatever only matters while it is looked at. */
    void stopPageJobs() {
        if (running != null && !running.volume) cancel = true;
    }

    /** Stop button. Only page jobs can be stopped; vold work runs to the end. */
    void cancel() {
        stopPageJobs();
    }

    private boolean start(final Kind k, final Body body) {
        if (running != null) return false;
        running = k;
        cancel = false;
        progText = app.getString(R.string.sd_working);
        progPct = -1;
        if (k.volume) wake.acquire(60 * 60 * 1000L);
        exec.execute(new Runnable() {
            @Override public void run() {
                Result r;
                try {
                    r = body.run();
                } catch (Cancelled c) {
                    r = null;
                } catch (Exception e) {
                    Log.w(TAG, k + " failed", e);
                    r = new Result(false, app.getString(R.string.sd_failed), reason(e));
                } finally {
                    if (k.volume) wake.release();
                }
                final Result res = r;
                main.post(new Runnable() {
                    @Override public void run() {
                        running = null;
                        if (res == null) return;  // stopped on purpose, nothing to say
                        if (listener != null) listener.onDone(k, res);
                        else { doneKind = k; doneUnseen = res; }
                    }
                });
            }
        });
        return true;
    }

    private void progress(final String text, final int pct) {
        main.post(new Runnable() {
            @Override public void run() {
                progText = text;
                progPct = pct;
                if (listener != null && running != null) listener.onProgress(running, text, pct);
            }
        });
    }

    private void checkCancel() throws Cancelled {
        if (cancel) throw new Cancelled();
    }

    private static String reason(Throwable e) {
        String m = e.getMessage();
        return m != null && !m.isEmpty() ? m : e.getClass().getSimpleName();
    }

    // ---------------------------------------------------------------- vold work

    boolean check(final String id) {
        return start(Kind.CHECK, new Body() {
            @Override public Result run() throws Exception {
                pausePlayers();
                SdCard c = SdCard.byId(app, id);
                if (c == null) return gone();
                if (c.mounted()) {
                    progress(app.getString(R.string.sd_unmounting), -1);
                    c = unmountAndWait(id);
                    if (c == null) return gone();
                    if (c.mounted()) return new Result(false, app.getString(R.string.sd_check), app.getString(R.string.sd_eject_failed));
                }
                // vold runs fsck_msdos -p -f before every vfat mount (PublicVolume::doMount, fs/Vfat.cpp)
                progress(app.getString(R.string.sd_checking), -1);
                String since = logStamp();
                c = mountAndWait(id);
                return checkReport(c, since);
            }
        });
    }

    boolean format(final String id) {
        return start(Kind.FORMAT, new Body() {
            @Override public Result run() throws Exception {
                pausePlayers();
                progress(app.getString(R.string.sd_formatting), -1);
                String since = logStamp();
                long t0 = System.currentTimeMillis();
                Exception err = null;
                try {
                    // vold: unmount, BLKDISCARD the partition, newfs_msdos (PublicVolume::doFormat)
                    SdCard.format(app, id);
                } catch (Exception e) {
                    // MountService gives up waiting after a minute; vold keeps going
                    if (System.currentTimeMillis() - t0 < 55000) err = e;
                    else Log.i(TAG, "format still running after the binder timeout", e);
                }
                SdCard c = waitWhileBusy(id, 60 * 60 * 1000L);
                if (c == null) return gone();
                String discard = discardLine(since);
                if (err != null) {
                    if (!c.mounted()) mountAndWait(id);
                    return new Result(false, app.getString(R.string.sd_format),
                            app.getString(R.string.sd_format_failed, reason(err)));
                }
                progress(app.getString(R.string.sd_mounting), -1);
                if (!c.mounted()) c = mountAndWait(id);
                if (c == null) return gone();
                if (!c.mounted()) {
                    return new Result(false, app.getString(R.string.sd_format), app.getString(R.string.sd_mount_failed));
                }
                return new Result(true, app.getString(R.string.sd_format),
                        app.getString(R.string.sd_format_done, freeText(c)) + discard);
            }
        });
    }

    boolean eject(final String id) {
        return start(Kind.EJECT, new Body() {
            @Override public Result run() throws Exception {
                pausePlayers();
                progress(app.getString(R.string.sd_unmounting), -1);
                SdCard c = unmountAndWait(id);
                if (c == null || !c.mounted()) {
                    return new Result(true, app.getString(R.string.sd_eject), app.getString(R.string.sd_ejected));
                }
                return new Result(false, app.getString(R.string.sd_eject), app.getString(R.string.sd_eject_failed));
            }
        });
    }

    boolean mount(final String id) {
        return start(Kind.MOUNT, new Body() {
            @Override public Result run() throws Exception {
                progress(app.getString(R.string.sd_checking), -1);
                String since = logStamp();
                SdCard c = mountAndWait(id);
                if (c != null && c.mounted()) {
                    return new Result(true, app.getString(R.string.sd_mount), app.getString(R.string.sd_mounted, freeText(c)));
                }
                return checkReport(c, since);
            }
        });
    }

    private Result gone() {
        return new Result(false, app.getString(R.string.sd_title), app.getString(R.string.sd_none));
    }

    private SdCard unmountAndWait(String id) throws Exception {
        try {
            SdCard.unmount(app, id);
        } catch (Exception e) {
            // a timeout or "busy"; the state below tells
            Log.w(TAG, "unmount", e);
        }
        return waitFor(id, 3 * 60 * 1000L, SdCard.UNMOUNTED, SdCard.UNMOUNTABLE, SdCard.MOUNTED, SdCard.MOUNTED_RO);
    }

    private SdCard mountAndWait(String id) throws Exception {
        SdCard c = waitWhileBusy(id, 60 * 60 * 1000L);
        if (c == null || c.mounted()) return c;
        try {
            SdCard.mount(app, id);
        } catch (Exception e) {
            // a long check outlasts MountService's one minute wait; keep watching the state
            Log.w(TAG, "mount", e);
        }
        return waitWhileBusy(id, 60 * 60 * 1000L);
    }

    /** Poll vold's state until it is one of {@code want} (or the time is up; or null: card gone). */
    private SdCard waitFor(String id, long ms, int... want) throws Exception {
        long until = System.currentTimeMillis() + ms;
        while (true) {
            SdCard c = SdCard.byId(app, id);
            if (c == null || c.state == SdCard.REMOVED || c.state == SdCard.BAD_REMOVAL) return null;
            if (!c.busy()) for (int w : want) if (c.state == w) return c;
            if (System.currentTimeMillis() > until) return c;
            Thread.sleep(500);
        }
    }

    private SdCard waitWhileBusy(String id, long ms) throws Exception {
        // give vold a moment to pick the request up before trusting a "not busy" state
        Thread.sleep(300);
        return waitFor(id, ms, SdCard.UNMOUNTED, SdCard.UNMOUNTABLE, SdCard.MOUNTED, SdCard.MOUNTED_RO);
    }

    private String freeText(SdCard c) {
        try {
            StatFs s = new StatFs(c.internalPath);
            return Formatter.formatShortFileSize(app, s.getAvailableBytes());
        } catch (RuntimeException e) {
            return "?";
        }
    }

    /** Music from the card has to stop before it is unmounted; vold kills whoever holds files open. */
    private void pausePlayers() {
        try {
            MediaSessionManager m = (MediaSessionManager) app.getSystemService(Context.MEDIA_SESSION_SERVICE);
            boolean paused = false;
            for (MediaController c : m.getActiveSessions(null)) {
                PlaybackState s = c.getPlaybackState();
                if (s != null && s.getState() == PlaybackState.STATE_PLAYING) {
                    c.getTransportControls().pause();
                    paused = true;
                }
            }
            if (paused) Thread.sleep(1000);
        } catch (Exception e) {
            Log.w(TAG, "pause players", e);
        }
    }

    // ---- what vold and fsck_msdos said (READ_LOGS) ----

    private static final Pattern LOGLINE =
            Pattern.compile("^(\\d\\d-\\d\\d \\d\\d:\\d\\d:\\d\\d\\.\\d{3})\\s+\\d+\\s+\\d+\\s+[VDIWEF]\\s+(\\S+)\\s*: (.*)$");

    private static String logStamp() {
        return new SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US).format(new Date(System.currentTimeMillis() - 1000));
    }

    /**
     * {tag, message} pairs logged at or after {@code since}. fsck_msdos logs to both buffers;
     * vold's SLOG lines are tagged "Vold", its LOG()/PLOG() lines "vold" (base logging, system buffer).
     */
    private static List<String[]> logSince(String since) {
        List<String[]> out = new ArrayList<>();
        Process p = null;
        try {
            p = Runtime.getRuntime().exec(new String[] {"/system/bin/logcat", "-d", "-b", "main", "-b", "system",
                    "-v", "threadtime", "-s", "fsck_msdos:V", "Vold:V", "vold:V"});
            BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()));
            String line;
            while ((line = r.readLine()) != null) {
                Matcher m = LOGLINE.matcher(line);
                if (!m.matches() || m.group(1).compareTo(since) < 0) continue;
                out.add(new String[] {m.group(2), m.group(3).trim()});
            }
        } catch (Exception e) {
            Log.w(TAG, "logcat", e);
        } finally {
            if (p != null) p.destroy();
        }
        return out;
    }

    private Result checkReport(SdCard c, String since) {
        String title = app.getString(R.string.sd_check);
        List<String[]> log = logSince(since);
        int questions = 0, fixed = 0;
        boolean recheck = false;
        StringBuilder detail = new StringBuilder();
        int lines = 0;
        for (String[] l : log) {
            if ("fsck_msdos".equals(l[0])) {
                String msg = l[1];
                if (msg.isEmpty()) continue;
                if (msg.endsWith("?")) questions++;
                if (msg.equals("FIXED")) fixed++;
                if (lines < 40) { detail.append(msg).append('\n'); lines++; }
            } else if (l[1].contains("rechecking")) {
                recheck = true;
            }
        }
        String head;
        boolean ok = c != null && c.mounted();
        if (c == null) {
            return gone();
        } else if (!ok) {
            head = app.getString(R.string.sd_check_unrepaired);
        } else if (log.isEmpty()) {
            head = app.getString(R.string.sd_check_nolog);
        } else if (fixed > 0 || recheck) {
            head = app.getString(R.string.sd_check_fixed, Math.max(fixed, 1));
        } else if (questions > 0) {
            head = app.getString(R.string.sd_check_found, questions);
        } else {
            head = app.getString(R.string.sd_check_clean);
        }
        if (detail.length() > 0) head += "\n\n" + detail.toString().trim();
        return new Result(ok, title, head);
    }

    private String discardLine(String since) {
        for (String[] l : logSince(since)) {
            if (!"vold".equals(l[0])) continue;  // WipeBlockDevice, Utils.cpp
            if (l[1].startsWith("Discard success")) return "\n\n" + app.getString(R.string.sd_discard_ok);
            if (l[1].startsWith("Discard failure")) return "\n\n" + app.getString(R.string.sd_discard_failed);
        }
        return "";
    }

    // ---------------------------------------------------------------- speed test

    /** A test file left behind by a test that was interrupted (process killed, card pulled). */
    void cleanLeftovers(final SdCard c) {
        exec.execute(new Runnable() {
            @Override public void run() {
                File root = c.root();
                if (root != null) removeSpeedDir(root);
            }
        });
    }

    private static void removeSpeedDir(File root) {
        File dir = new File(root, SPEED_DIR);
        File[] in = dir.listFiles();
        if (in != null) for (File f : in) f.delete();
        dir.delete();
    }

    boolean speed(final String id, final int mb) {
        return start(Kind.SPEED, new Body() {
            @Override public Result run() throws Exception {
                SdCard c = SdCard.byId(app, id);
                File root = c != null ? c.root() : null;
                if (root == null) return gone();
                String title = app.getString(R.string.sd_speed);
                long size = mb * 1024L * 1024L;
                if (new StatFs(root.getPath()).getAvailableBytes() < size + 32L * 1024 * 1024) {
                    return new Result(false, title, app.getString(R.string.sd_speed_nospace));
                }
                File dir = new File(root, SPEED_DIR);
                File f = new File(dir, "test.bin");
                byte[] buf = new byte[1024 * 1024];
                new Random().nextBytes(buf);
                try {
                    if (!dir.isDirectory() && !dir.mkdir()) throw new java.io.IOException("can't create " + dir);
                    long t0 = System.nanoTime();
                    FileOutputStream out = new FileOutputStream(f);
                    try {
                        for (int i = 0; i < mb; i++) {
                            checkCancel();
                            out.write(buf);
                            if (i % 4 == 0) progress(app.getString(R.string.sd_speed_writing), i * 50 / mb);
                        }
                        out.getFD().sync();  // count the time until it is on the card, not in memory
                    } finally {
                        out.close();
                    }
                    double write = mb / ((System.nanoTime() - t0) / 1e9);

                    // Without this the file would come straight back from RAM (64 MB fits easily in 1 GB).
                    progress(app.getString(R.string.sd_speed_reading), 50);
                    boolean dropped = Root.requestAndWait("sdcard:dropcache", 20000);
                    checkCancel();

                    t0 = System.nanoTime();
                    FileInputStream in = new FileInputStream(f);
                    long got = 0;
                    int reads = 0;
                    try {
                        int n;
                        while ((n = in.read(buf)) > 0) {
                            checkCancel();
                            got += n;
                            if (++reads % 8 == 0) progress(app.getString(R.string.sd_speed_reading), 50 + (int) (got * 50 / size));
                        }
                    } finally {
                        in.close();
                    }
                    double read = (got / 1048576.0) / ((System.nanoTime() - t0) / 1e9);
                    String text = app.getString(R.string.sd_speed_result,
                            String.format(Locale.US, "%.1f", write), String.format(Locale.US, "%.1f", read))
                            + "\n\n" + app.getString(R.string.sd_speed_how, mb)
                            + "\n" + app.getString(dropped ? R.string.sd_speed_uncached : R.string.sd_speed_cached);
                    return new Result(true, title, text);
                } finally {
                    f.delete();
                    dir.delete();
                }
            }
        });
    }

    // ---------------------------------------------------------------- junk

    boolean scan(final String id) {
        return start(Kind.SCAN, new Body() {
            @Override public Result run() throws Exception {
                SdCard c = SdCard.byId(app, id);
                File root = c != null ? c.root() : null;
                if (root == null) return gone();
                // without media_rw (WRITE_MEDIA_STORAGE, granted at boot) the mount is closed to us
                if (root.list() == null) return new Result(false, app.getString(R.string.sd_junk), app.getString(R.string.sd_noaccess));
                Junk j = new Junk();
                j.cardId = id;
                j.internal = c.internalPath;
                j.visible = c.path;
                walk(root, 0, j, new int[1]);
                return new Result(true, app.getString(R.string.sd_junk), null, j, -1, false);
            }
        });
    }

    /** Collects junk under dir; true if nothing but junk is in it (it will be empty afterwards). */
    private boolean walk(File dir, int depth, Junk j, int[] dirs) throws Cancelled {
        checkCancel();
        if (++dirs[0] % 20 == 0) progress(app.getString(R.string.sd_junk_looking, dirs[0]), -1);
        File[] kids = dir.listFiles();
        if (kids == null) return false;
        boolean empty = true;
        for (File k : kids) {
            String n = k.getName().toLowerCase(Locale.US);
            if (k.isDirectory()) {
                if (depth == 0 && (n.equals("android") || n.equals(".android_secure") || n.equals(SPEED_DIR))) {
                    empty = false;  // apps' own data and Android's: not ours to judge
                } else if (depth == 0 && n.equals("lost.dir")) {
                    // what fsck salvaged; vold recreates the folder on every mount, so only its contents go
                    File[] lost = k.listFiles();
                    if (lost != null) for (File l : lost) j.add(new Item(l, LOST, du(l)));
                    empty = false;
                } else if (n.equals(".thumbnails")) {
                    j.add(new Item(k, THUMB_DIR, du(k)));
                } else if (walk(k, depth + 1, j, dirs) && depth >= 1) {
                    j.add(new Item(k, EMPTY_DIR, 0));  // after its contents: deleted deepest first
                } else {
                    empty = false;  // top-level folders stay even when empty
                }
            } else {
                int cat = junkFile(k);
                if (cat >= 0) j.add(new Item(k, cat, k.length()));
                else empty = false;
            }
        }
        return empty;
    }

    /** Category of a junk file, or -1. Only these exact names; ._ files must really be AppleDouble. */
    static int junkFile(File f) {
        String n = f.getName().toLowerCase(Locale.US);
        if (n.equals("thumbs.db")) return THUMBS_DB;
        if (n.equals(".ds_store")) return DS_STORE;
        if (n.equals("desktop.ini")) return DESKTOP_INI;
        if (n.startsWith("._") && appleDouble(f)) return APPLE_DOUBLE;
        return -1;
    }

    /** macOS resource-fork files start with the AppleDouble magic 00 05 16 07. */
    private static boolean appleDouble(File f) {
        byte[] b = new byte[4];
        try (FileInputStream in = new FileInputStream(f)) {
            return in.read(b) == 4 && b[0] == 0 && b[1] == 5 && b[2] == 0x16 && b[3] == 7;
        } catch (Exception e) {
            return false;
        }
    }

    private static long du(File f) {
        if (!f.isDirectory()) return f.length();
        long s = 0;
        File[] in = f.listFiles();
        if (in != null) for (File k : in) s += du(k);
        return s;
    }

    boolean clean(final Junk j) {
        return start(Kind.CLEAN, new Body() {
            @Override public Result run() throws Exception {
                // the card must still be the one that was searched, mounted at the same place
                SdCard c = SdCard.byId(app, j.cardId);
                if (c == null || c.root() == null || !c.internalPath.equals(j.internal)) return gone();
                List<String> gone = new ArrayList<>();
                int done = 0, failed = 0, i = 0;
                try {
                for (Item it : j.items) {
                    checkCancel();
                    if (++i % 10 == 0) progress(app.getString(R.string.sd_junk_deleting), i * 100 / j.items.size());
                    if (!it.f.getPath().startsWith(j.internal + "/")) { failed++; continue; }
                    boolean ok;
                    switch (it.cat) {
                        case EMPTY_DIR:
                            ok = it.f.isDirectory() && it.f.delete();  // refuses if anything is inside
                            if (ok) gone.add(it.f.getPath());
                            break;
                        case THUMB_DIR:
                        case LOST:
                            ok = deleteTree(it.f, gone);
                            break;
                        default:
                            ok = it.f.isFile() && junkFile(it.f) == it.cat && it.f.delete();
                            if (ok) gone.add(it.f.getPath());
                    }
                    if (ok) done++; else failed++;
                }
                } finally {
                    // also when stopped half way: what is gone must leave the media database
                    rescan(gone, j);
                }
                String text = app.getString(R.string.sd_junk_done, done, Formatter.formatShortFileSize(app, j.total));
                if (failed > 0) text += "\n" + app.getString(R.string.sd_junk_skipped, failed);
                return new Result(true, app.getString(R.string.sd_junk), text);
            }
        });
    }

    private boolean deleteTree(File f, List<String> gone) throws Cancelled {
        checkCancel();
        if (f.isDirectory()) {
            File[] in = f.listFiles();
            if (in != null) for (File k : in) deleteTree(k, gone);
        }
        boolean ok = f.delete();
        if (ok) gone.add(f.getPath());
        return ok;
    }

    /**
     * Drop the deleted files from the media database. Scanning a path that no longer exists
     * removes its row (MediaScanner.scanSingleFile -> prescan). The scanner wants /storage paths.
     */
    private void rescan(List<String> paths, Junk j) {
        if (paths.isEmpty()) return;
        int n = Math.min(paths.size(), 5000);
        String[] vis = new String[n];
        for (int i = 0; i < n; i++) {
            String p = paths.get(i);
            vis[i] = j.visible.isEmpty() ? p : j.visible + p.substring(j.internal.length());
        }
        MediaScannerConnection.scanFile(app, vis, null, null);
    }

    // ---------------------------------------------------------------- what a format would erase

    boolean count(final String id) {
        return start(Kind.COUNT, new Body() {
            @Override public Result run() throws Exception {
                SdCard c = SdCard.byId(app, id);
                File root = c != null ? c.root() : null;
                // unknown count (-1) rather than a wrong "0 files" when the mount is closed to us
                if (root == null || root.list() == null) return new Result(true, null, null, null, -1, false);
                progress(app.getString(R.string.sd_counting), -1);
                long[] n = new long[1];
                boolean more = countTree(root, n, System.currentTimeMillis() + 8000);
                return new Result(true, null, null, null, n[0], more);
            }
        });
    }

    /** Counts files and folders; true if it stopped early (too many, or took too long). */
    private boolean countTree(File dir, long[] n, long until) throws Cancelled {
        checkCancel();
        File[] in = dir.listFiles();
        if (in == null) return false;
        for (File f : in) {
            if (++n[0] >= 100000 || System.currentTimeMillis() > until) return true;
            if (f.isDirectory() && countTree(f, n, until)) return true;
        }
        return false;
    }
}
