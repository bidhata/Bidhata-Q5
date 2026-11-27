package org.bidhata.voice;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The last rendered pieces, so a sentence read again (pause and resume in a reader, going back a
 * page, a repeated sample) plays at once instead of costing seconds of CPU.
 */
final class RenderCache {
    private RenderCache() { }

    /** About 3 minutes of 22–24 kHz speech. */
    private static final long BUDGET_BYTES = 8L << 20;

    private static final LinkedHashMap<String, short[]> MAP = new LinkedHashMap<String, short[]>(32, 0.75f, true);
    private static long sBytes;

    static String key(Voice v, int sid, float speed, String text) {
        return key(v.id, sid, speed, text);
    }

    /** voiceId: a pack id, or "edge:" + an online voice name. */
    static String key(String voiceId, int sid, float speed, String text) {
        return voiceId + '|' + sid + '|' + Math.round(speed * 100) + '|' + text;
    }

    static synchronized short[] get(String key) { return MAP.get(key); }

    static synchronized void put(String key, short[] pcm) {
        long size = pcm.length * 2L;
        if (size > BUDGET_BYTES / 4) return;
        short[] old = MAP.put(key, pcm);
        if (old != null) sBytes -= old.length * 2L;
        sBytes += size;
        Iterator<Map.Entry<String, short[]>> it = MAP.entrySet().iterator();
        while (sBytes > BUDGET_BYTES && it.hasNext()) {
            sBytes -= it.next().getValue().length * 2L;
            it.remove();
        }
    }

    static synchronized void clear() {
        MAP.clear();
        sBytes = 0;
    }
}
