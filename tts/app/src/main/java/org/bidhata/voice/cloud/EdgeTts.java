package org.bidhata.voice.cloud;

import java.io.IOException;
import java.security.SecureRandom;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;

/**
 * Client for Microsoft Edge's "Read aloud" neural voices (the free, unofficial endpoint the edge-tts
 * project talks to). Written for this app after edge-tts's communicate.py: same URL, headers and
 * messages, its own code. One WebSocket is kept and reused for consecutive sentences: speech.config once per
 * connection, then one SSML message per sentence, answered by binary audio frames and turn.end.
 *
 * Not thread-safe by design: one caller at a time (the methods are synchronized), except
 * {@link #abort()}, which may be called from any thread to break off a running request.
 */
public final class EdgeTts {
    public static final String HOST = "speech.platform.bing.com";
    private static final String PATH = "/consumer/speech/synthesize/readaloud/edge/v1?TrustedClientToken="
            + EdgeToken.CLIENT_TOKEN;
    private static final String CHROMIUM_FULL = "143.0.3650.75";
    private static final String CHROMIUM_MAJOR = "143";
    /**
     * On a kept connection the service answers within a few hundred ms (turn.start); silence
     * for this long means the socket died quietly (Wi-Fi sleep, NAT), and a fresh one is tried.
     */
    private static final int REUSED_FIRST_REPLY_MS = 1200;

    /**
     * 24 kHz mono MP3 at 96 kbit/s. The service refuses raw/RIFF PCM and Ogg on this endpoint
     * (close 1007); of what it accepts (MP3 48 or 96 kbit/s, WebM Opus) this one sounds best and
     * gave the first audio soonest in tests (about 0.6 s against 1.1 s for 48 kbit/s).
     */
    public static final String MP3_24K = "audio-24khz-96kbitrate-mono-mp3";

    /** Receives audio as it arrives. */
    public interface Audio {
        void data(String contentType, byte[] b, int off, int len) throws IOException;
    }

    /** Asked between messages: true to give up (the connection is then closed). */
    public interface Stop { boolean stopped(); }

    private static final SecureRandom RANDOM = new SecureRandom();

    private final String format;
    private final int timeoutMs;
    private volatile WebSocket ws;
    private boolean configured;
    private volatile long lastUse;

    public EdgeTts(String format, int timeoutMs) {
        this.format = format;
        this.timeoutMs = timeoutMs;
    }

    /** Opens the connection now (network warm-up), if there is none. */
    public synchronized void connect() throws IOException {
        WebSocket w = ws;
        if (w != null && !w.isClosed()) return;
        configured = false;
        try {
            ws = open();
        } catch (WebSocket.HandshakeException e) {
            // 403 with a Date header: our clock is off and the token with it; adjust and retry once
            if (e.status != 403 || e.date == null) throw e;
            long server = parseHttpDate(e.date);
            if (server <= 0) throw e;
            EdgeToken.adjustSkew(server);
            ws = open();
        }
        lastUse = System.currentTimeMillis();
    }

    private WebSocket open() throws IOException {
        Map<String, String> h = new LinkedHashMap<String, String>();
        h.put("Pragma", "no-cache");
        h.put("Cache-Control", "no-cache");
        h.put("Origin", "chrome-extension://jdiccldimpdaibmpdkjnbmckianbfold");
        h.put("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/"
                + CHROMIUM_MAJOR + ".0.0.0 Safari/537.36 Edg/" + CHROMIUM_MAJOR + ".0.0.0");
        h.put("Accept-Language", "en-US,en;q=0.9");
        h.put("Cookie", "muid=" + hexId() + ";");
        String path = PATH + "&ConnectionId=" + hexId().toLowerCase(Locale.US)
                + "&Sec-MS-GEC=" + EdgeToken.current() + "&Sec-MS-GEC-Version=2-" + CHROMIUM_FULL;
        return WebSocket.connect(HOST, path, h, timeoutMs);
    }

    /** Milliseconds since the connection was last used; -1 if there is none. */
    public long idleMs() {
        WebSocket w = ws;
        return w == null || w.isClosed() ? -1 : System.currentTimeMillis() - lastUse;
    }

    public boolean isOpen() {
        WebSocket w = ws;
        return w != null && !w.isClosed();
    }

    /** Closes the connection (idle timer, stop mid-sentence). Safe from any thread. */
    public void abort() {
        WebSocket w = ws;
        if (w != null) w.close();
    }

    /**
     * Speaks one piece of SSML-ready text in the given voice ("bn-IN-TanishaaNeural"). Audio goes to
     * {@code out} as it arrives. A reused connection that turns out dead is replaced once, but only
     * when nothing of this piece has been delivered yet.
     *
     * @param rate  speed change in percent (0 = normal, 20 = 20 % faster, -50 = half speed)
     * @return the number of audio bytes delivered
     */
    public synchronized long speak(String voice, int rate, String text, Audio out, Stop stop) throws IOException {
        for (int attempt = 0; ; attempt++) {
            boolean reused = isOpen();
            final long[] got = {0};
            try {
                connect();
                return turn(voice, rate, text, out, stop, got, reused);
            } catch (IOException e) {
                abort();
                if (attempt > 0 || !reused || got[0] > 0 || (stop != null && stop.stopped())) throw e;
                // the kept connection had died (Wi-Fi sleep, server idle close): once more, fresh
            }
        }
    }

    private long turn(String voice, int rate, String text, Audio out, Stop stop, long[] got, boolean reused)
            throws IOException {
        WebSocket w = ws;
        w.setReadTimeout(reused ? REUSED_FIRST_REPLY_MS : timeoutMs);
        if (!configured) {
            w.sendText("X-Timestamp:" + jsDate() + "\r\n"
                    + "Content-Type:application/json; charset=utf-8\r\n"
                    + "Path:speech.config\r\n\r\n"
                    + "{\"context\":{\"synthesis\":{\"audio\":{\"metadataoptions\":{"
                    + "\"sentenceBoundaryEnabled\":\"false\",\"wordBoundaryEnabled\":\"false\"},"
                    + "\"outputFormat\":\"" + format + "\"}}}}\r\n");
            configured = true;
        }
        String id = hexId().toLowerCase(Locale.US);
        w.sendText("X-RequestId:" + id + "\r\n"
                + "Content-Type:application/ssml+xml\r\n"
                + "X-Timestamp:" + jsDate() + "Z\r\n"     // the stray Z is what Edge sends
                + "Path:ssml\r\n\r\n"
                + ssml(voice, rate, text));
        lastUse = System.currentTimeMillis();
        while (true) {
            if (stop != null && stop.stopped()) throw new IOException("stopped");
            WebSocket.Message m = w.read();
            if (reused) { reused = false; w.setReadTimeout(timeoutMs); }
            lastUse = System.currentTimeMillis();
            if (m.text) {
                String s = new String(m.data, "UTF-8");
                int end = s.indexOf("\r\n\r\n");
                String head = end < 0 ? s : s.substring(0, end);
                String reqId = header(head, "X-RequestId");
                if (reqId != null && !reqId.equalsIgnoreCase(id)) continue;   // an older turn
                // a piece with nothing to say (only punctuation) ends with no audio: not an error
                if ("turn.end".equals(header(head, "Path"))) return got[0];
                // turn.start, response, audio.metadata: nothing we need
            } else {
                byte[] d = m.data;
                if (d.length < 2) throw new IOException("short binary frame");
                int hl = ((d[0] & 0xFF) << 8) | (d[1] & 0xFF);
                if (hl + 2 > d.length) throw new IOException("bad binary header length");
                String head = new String(d, 2, hl, "UTF-8");
                String reqId = header(head, "X-RequestId");
                if (reqId != null && !reqId.equalsIgnoreCase(id)) continue;
                if (!"audio".equals(header(head, "Path"))) continue;
                int off = 2 + hl, len = d.length - off;
                if (len == 0) continue;                    // the empty frame at the end
                got[0] += len;
                out.data(header(head, "Content-Type"), d, off, len);
            }
        }
    }

    /** Closes the connection if it has been idle this long. */
    public void closeIfIdle(long ms) {
        long idle = idleMs();
        if (idle >= ms) abort();
    }

    // --- message parts -------------------------------------------------------------------------

    /** "bn-IN-TanishaaNeural" to the long name Edge itself sends. */
    static String longName(String voice) {
        int a = voice.indexOf('-'), b = a < 0 ? -1 : voice.indexOf('-', a + 1);
        if (b < 0) return voice;
        String lang = voice.substring(0, a), region = voice.substring(a + 1, b), name = voice.substring(b + 1);
        int dash = name.indexOf('-');
        if (dash >= 0) { region = region + "-" + name.substring(0, dash); name = name.substring(dash + 1); }
        return "Microsoft Server Speech Text to Speech Voice (" + lang + "-" + region + ", " + name + ")";
    }

    static String ssml(String voice, int rate, String text) {
        return "<speak version='1.0' xmlns='http://www.w3.org/2001/10/synthesis' xml:lang='en-US'>"
                + "<voice name='" + longName(voice) + "'>"
                + "<prosody pitch='+0Hz' rate='" + (rate >= 0 ? "+" : "") + rate + "%' volume='+0%'>"
                + escape(text)
                + "</prosody></voice></speak>";
    }

    /** XML-escapes and blanks the control characters the service refuses (e.g. vertical tab). */
    public static String escape(String s) {
        StringBuilder sb = new StringBuilder(s.length() + 16);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '&': sb.append("&amp;"); break;
                case '<': sb.append("&lt;"); break;
                case '>': sb.append("&gt;"); break;
                case '"': sb.append("&quot;"); break;
                case '\'': sb.append("&apos;"); break;
                default:
                    sb.append((c <= 8 || c == 11 || c == 12 || (c >= 14 && c <= 31)) ? ' ' : c);
            }
        }
        return sb.toString();
    }

    private static String header(String head, String name) {
        for (String l : head.split("\r\n")) {
            int c = l.indexOf(':');
            if (c > 0 && l.substring(0, c).trim().equalsIgnoreCase(name)) return l.substring(c + 1).trim();
        }
        return null;
    }

    private static String jsDate() {
        SimpleDateFormat f = new SimpleDateFormat("EEE MMM dd yyyy HH:mm:ss 'GMT+0000 (Coordinated Universal Time)'", Locale.US);
        f.setTimeZone(TimeZone.getTimeZone("UTC"));
        return f.format(new Date(EdgeToken.now() * 1000));
    }

    static long parseHttpDate(String s) {
        try {
            SimpleDateFormat f = new SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US);
            f.setTimeZone(TimeZone.getTimeZone("GMT"));
            return f.parse(s).getTime() / 1000;
        } catch (Exception e) {
            return -1;
        }
    }

    private static String hexId() {
        byte[] b = new byte[16];
        RANDOM.nextBytes(b);
        return EdgeToken.hex(b);
    }
}
