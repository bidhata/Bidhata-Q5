package org.bidhata.voice.cloud;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * Just enough of a wss:// client (RFC 6455) for the speech service: the upgrade handshake, masked
 * text frames out, text and binary messages in (fragments joined), ping/pong and close. No
 * extensions (no compression is offered). Plain Java on SSLSocket, so the same code runs in the
 * host test and on Android 6 (API 23: only classes and methods that exist there).
 */
public final class WebSocket {
    /** The upgrade was refused: HTTP status and the server's Date header (for clock skew). */
    public static final class HandshakeException extends IOException {
        public final int status;
        public final String date;
        HandshakeException(int status, String line, String date) {
            super("websocket upgrade refused: " + line);
            this.status = status;
            this.date = date;
        }
    }

    /** One complete message. */
    public static final class Message {
        public final boolean text;
        public final byte[] data;
        Message(boolean text, byte[] data) { this.text = text; this.data = data; }
    }

    private static final int MAX_MESSAGE = 4 << 20;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final SSLSocket socket;
    private final InputStream in;
    private final OutputStream out;
    private volatile boolean closed;

    private WebSocket(SSLSocket s, InputStream in) throws IOException {
        socket = s;
        this.in = in;
        out = s.getOutputStream();
    }

    /**
     * Opens wss://host/path. Connect and read timeouts are socket timeouts; name lookup has none,
     * so callers that need a deadline wait on another thread.
     */
    public static WebSocket connect(String host, String pathAndQuery, Map<String, String> headers,
                                    int timeoutMs) throws IOException {
        Socket plain = new Socket();
        SSLSocket s = null;
        try {
            plain.connect(new InetSocketAddress(host, 443), timeoutMs);
            plain.setSoTimeout(timeoutMs);
            plain.setTcpNoDelay(true);
            s = (SSLSocket) ((SSLSocketFactory) SSLSocketFactory.getDefault()).createSocket(plain, host, 443, true);
            secure(s, host);
            InputStream in = new BufferedInputStream(s.getInputStream(), 16384);
            WebSocket ws = new WebSocket(s, in);
            ws.handshake(host, pathAndQuery, headers);
            return ws;
        } catch (IOException e) {
            try { (s != null ? s : plain).close(); } catch (IOException ignored) { }
            throw e;
        } catch (RuntimeException e) {
            try { (s != null ? s : plain).close(); } catch (IOException ignored) { }
            throw e;
        }
    }

    /** SNI and a host name check: a bare SSLSocket does neither for us on Android. */
    private static void secure(SSLSocket s, String host) throws IOException {
        boolean android = "Dalvik".equals(System.getProperty("java.vm.name"));
        if (android) {
            // OpenSSLSocketImpl.setHostname turns on SNI (what HttpsURLConnection does too)
            try {
                s.getClass().getMethod("setHostname", String.class).invoke(s, host);
            } catch (Exception ignored) {
                // not that implementation: it then takes SNI from createSocket's host argument
            }
            s.startHandshake();
            if (!HttpsURLConnection.getDefaultHostnameVerifier().verify(host, s.getSession())) {
                throw new IOException("certificate does not match " + host);
            }
        } else {
            // the JDK (host test) sends SNI from createSocket's host and checks the name with
            // this; called by reflection, the method is API 24 and never runs on the player
            SSLParameters p = s.getSSLParameters();
            try {
                SSLParameters.class.getMethod("setEndpointIdentificationAlgorithm", String.class).invoke(p, "HTTPS");
            } catch (Exception e) {
                throw new IOException("no host name check available: " + e);
            }
            s.setSSLParameters(p);
            s.startHandshake();
        }
    }

    private void handshake(String host, String path, Map<String, String> headers) throws IOException {
        byte[] nonce = new byte[16];
        RANDOM.nextBytes(nonce);
        String key = base64(nonce);
        StringBuilder sb = new StringBuilder();
        sb.append("GET ").append(path).append(" HTTP/1.1\r\n");
        sb.append("Host: ").append(host).append("\r\n");
        sb.append("Upgrade: websocket\r\nConnection: Upgrade\r\n");
        sb.append("Sec-WebSocket-Key: ").append(key).append("\r\n");
        sb.append("Sec-WebSocket-Version: 13\r\n");
        for (Map.Entry<String, String> h : headers.entrySet()) {
            sb.append(h.getKey()).append(": ").append(h.getValue()).append("\r\n");
        }
        sb.append("\r\n");
        out.write(sb.toString().getBytes("UTF-8"));
        out.flush();

        String status = line();
        Map<String, String> resp = new LinkedHashMap<String, String>();
        for (String l = line(); l.length() > 0; l = line()) {
            int c = l.indexOf(':');
            if (c > 0) resp.put(l.substring(0, c).trim().toLowerCase(Locale.US), l.substring(c + 1).trim());
        }
        int code = 0;
        String[] parts = status.split(" ");
        if (parts.length > 1) {
            try { code = Integer.parseInt(parts[1]); } catch (NumberFormatException ignored) { }
        }
        if (code != 101) throw new HandshakeException(code, status, resp.get("date"));
        String accept = resp.get("sec-websocket-accept");
        String want;
        try {
            MessageDigest sha1 = MessageDigest.getInstance("SHA-1");
            want = base64(sha1.digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").getBytes("US-ASCII")));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IOException(e.toString());
        }
        if (!want.equals(accept)) throw new IOException("bad Sec-WebSocket-Accept");
        if (resp.get("sec-websocket-extensions") != null) throw new IOException("unasked extension: " + resp.get("sec-websocket-extensions"));
    }

    private String line() throws IOException {
        StringBuilder sb = new StringBuilder();
        while (true) {
            int b = in.read();
            if (b < 0) throw new EOFException("connection closed during handshake");
            if (b == '\n') break;
            if (b != '\r') sb.append((char) b);
            if (sb.length() > 8192) throw new IOException("header line too long");
        }
        return sb.toString();
    }

    public void setReadTimeout(int ms) throws IOException { socket.setSoTimeout(ms); }

    public boolean isClosed() { return closed; }

    public void sendText(String s) throws IOException { send(0x1, s.getBytes("UTF-8")); }

    private synchronized void send(int opcode, byte[] payload) throws IOException {
        if (closed) throw new IOException("websocket closed");
        int n = payload.length;
        byte[] head = new byte[14];
        int h = 0;
        head[h++] = (byte) (0x80 | opcode);
        if (n < 126) {
            head[h++] = (byte) (0x80 | n);
        } else if (n < 65536) {
            head[h++] = (byte) (0x80 | 126);
            head[h++] = (byte) (n >>> 8);
            head[h++] = (byte) n;
        } else {
            head[h++] = (byte) (0x80 | 127);
            for (int i = 7; i >= 0; i--) head[h++] = (byte) (i >= 4 ? 0 : n >>> (8 * i));
        }
        byte[] mask = new byte[4];
        RANDOM.nextBytes(mask);
        System.arraycopy(mask, 0, head, h, 4);
        h += 4;
        byte[] body = new byte[n];
        for (int i = 0; i < n; i++) body[i] = (byte) (payload[i] ^ mask[i & 3]);
        out.write(head, 0, h);
        out.write(body);
        out.flush();
    }

    /** The next text or binary message; control frames are handled here. EOF once closed. */
    public Message read() throws IOException {
        ByteArrayOutputStream msg = null;
        boolean text = false;
        while (true) {
            int b0 = in.read(), b1 = in.read();
            if (b0 < 0 || b1 < 0) { closed = true; throw new EOFException("connection closed"); }
            boolean fin = (b0 & 0x80) != 0;
            int op = b0 & 0x0F;
            long len = b1 & 0x7F;
            if (len == 126) len = (readByte() << 8) | readByte();
            else if (len == 127) { len = 0; for (int i = 0; i < 8; i++) len = (len << 8) | readByte(); }
            if (len < 0 || len > MAX_MESSAGE) throw new IOException("frame too large: " + len);
            byte[] mask = null;
            if ((b1 & 0x80) != 0) { mask = new byte[4]; readFully(mask); }
            byte[] payload = new byte[(int) len];
            readFully(payload);
            if (mask != null) for (int i = 0; i < payload.length; i++) payload[i] ^= mask[i & 3];

            if (op == 0x8) {                          // close: answer and stop
                try { send(0x8, payload.length >= 2 ? new byte[] {payload[0], payload[1]} : new byte[0]); } catch (IOException ignored) { }
                close();
                int code = payload.length >= 2 ? ((payload[0] & 0xFF) << 8) | (payload[1] & 0xFF) : 0;
                throw new EOFException("closed by server: " + code);
            }
            if (op == 0x9) { send(0xA, payload); continue; }   // ping
            if (op == 0xA) continue;                            // pong
            if (op == 0x1 || op == 0x2) {
                if (msg != null) throw new IOException("new message inside a fragmented one");
                text = op == 0x1;
                if (fin) return new Message(text, payload);
                msg = new ByteArrayOutputStream();
                msg.write(payload);
            } else if (op == 0x0) {
                if (msg == null) throw new IOException("continuation without a start");
                msg.write(payload);
                if (msg.size() > MAX_MESSAGE) throw new IOException("message too large");
                if (fin) return new Message(text, msg.toByteArray());
            } else {
                throw new IOException("unknown opcode " + op);
            }
        }
    }

    private long readByte() throws IOException {
        int b = in.read();
        if (b < 0) { closed = true; throw new EOFException("connection closed"); }
        return b;
    }

    private void readFully(byte[] b) throws IOException {
        int n = 0;
        while (n < b.length) {
            int k = in.read(b, n, b.length - n);
            if (k < 0) { closed = true; throw new EOFException("connection closed"); }
            n += k;
        }
    }

    /** Closes the socket at once (no close handshake wait); safe from any thread. */
    public void close() {
        closed = true;
        try { socket.close(); } catch (IOException ignored) { }
    }

    private static final char[] B64 = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/".toCharArray();

    /** java.util.Base64 is API 26 and android.util.Base64 is not on the host. */
    static String base64(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < b.length; i += 3) {
            int n = (b[i] & 0xFF) << 16;
            if (i + 1 < b.length) n |= (b[i + 1] & 0xFF) << 8;
            if (i + 2 < b.length) n |= b[i + 2] & 0xFF;
            sb.append(B64[(n >> 18) & 63]).append(B64[(n >> 12) & 63]);
            sb.append(i + 1 < b.length ? B64[(n >> 6) & 63] : '=');
            sb.append(i + 2 < b.length ? B64[n & 63] : '=');
        }
        return sb.toString();
    }
}
