package org.bidhata.launcher;

import java.lang.reflect.Method;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Asks the ROM's root helper (q5_autoeq service, started by init when bidhata.autoeq.req
 * changes) to do something the launcher may not: write JamesDSP's settings, install a boot
 * animation, set a volume limit. The target says what; the request value only has to change.
 *
 * The helper reads one target at a time, so requests go out one by one: each waits until the
 * helper reports it finished (bidhata.autoeq.done == the request) before the next is sent.
 * Otherwise two quick requests (a profile sets AutoEQ and a volume limit) would overwrite
 * each other.
 */
final class Root {

    private static final ExecutorService queue = Executors.newSingleThreadExecutor();
    private static final long WAIT_MS = 15000;
    private static long last;

    private Root() {}

    static void request(final String target) {
        queue.execute(new Runnable() {
            @Override public void run() { send(target, WAIT_MS); }
        });
    }

    /**
     * Same, but blocks (call it off the main thread) until the helper reports back.
     * False if it did not answer in time or the request could not be sent.
     */
    static boolean requestAndWait(final String target, final long waitMs) {
        java.util.concurrent.Future<Boolean> f = queue.submit(new java.util.concurrent.Callable<Boolean>() {
            @Override public Boolean call() { return send(target, waitMs); }
        });
        try {
            // requests queued ahead of this one may take up to WAIT_MS each
            return f.get(waitMs + 4 * WAIT_MS, java.util.concurrent.TimeUnit.MILLISECONDS);
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean send(String target, long waitMs) {
        try {
            Class<?> sp = Class.forName("android.os.SystemProperties");
            Method set = sp.getMethod("set", String.class, String.class);
            Method get = sp.getMethod("get", String.class, String.class);
            long id = Math.max(System.currentTimeMillis(), last + 1);
            last = id;
            String req = String.valueOf(id);
            set.invoke(null, "bidhata.autoeq.target", target);
            set.invoke(null, "bidhata.autoeq.req", req);
            long until = System.currentTimeMillis() + waitMs;
            while (System.currentTimeMillis() < until) {
                if (req.equals(get.invoke(null, "bidhata.autoeq.done", ""))) return true;
                Thread.sleep(100);
            }
            android.util.Log.w("BidhataRoot", "no answer for " + target + " (continuing)");
        } catch (Exception e) {
            android.util.Log.w("BidhataRoot", "request failed: " + target, e);
        }
        return false;
    }

    /** Read a system property ("" if unset); SystemProperties is hidden API. */
    static String sysprop(String key) {
        try {
            Class<?> sp = Class.forName("android.os.SystemProperties");
            Object v = sp.getMethod("get", String.class, String.class).invoke(null, key, "");
            return v != null ? v.toString() : "";
        } catch (Exception e) {
            return "";
        }
    }
}
