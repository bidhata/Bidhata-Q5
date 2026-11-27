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
            @Override public void run() { send(target); }
        });
    }

    private static void send(String target) {
        try {
            Class<?> sp = Class.forName("android.os.SystemProperties");
            Method set = sp.getMethod("set", String.class, String.class);
            Method get = sp.getMethod("get", String.class, String.class);
            long id = Math.max(System.currentTimeMillis(), last + 1);
            last = id;
            String req = String.valueOf(id);
            set.invoke(null, "bidhata.autoeq.target", target);
            set.invoke(null, "bidhata.autoeq.req", req);
            long until = System.currentTimeMillis() + WAIT_MS;
            while (System.currentTimeMillis() < until) {
                if (req.equals(get.invoke(null, "bidhata.autoeq.done", ""))) return;
                Thread.sleep(100);
            }
            android.util.Log.w("BidhataRoot", "no answer for " + target + " (continuing)");
        } catch (Exception e) {
            android.util.Log.w("BidhataRoot", "request failed: " + target, e);
        }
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
