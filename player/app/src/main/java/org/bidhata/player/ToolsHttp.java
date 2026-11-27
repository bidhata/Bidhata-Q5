package org.bidhata.player;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.Map;

/** Plain HttpURLConnection calls for the online tools. Background threads only. */
final class ToolsHttp {
    private ToolsHttp() { }

    /** MusicBrainz asks every client to say who it is. */
    static final String USER_AGENT = "BidhataPlayer/0.1 ( https://github.com/bidhata/Bidhata-Q5 )";
    private static final int TIMEOUT_MS = 15000;
    private static final int MAX_BODY = 4 * 1024 * 1024;

    static final class Response {
        final int code;
        final String body;
        final String retryAfter;
        Response(int code, String body, String retryAfter) { this.code = code; this.body = body; this.retryAfter = retryAfter; }
        boolean ok() { return code >= 200 && code < 300; }
    }

    static String enc(String s) {
        try { return URLEncoder.encode(s == null ? "" : s, "UTF-8"); } catch (IOException e) { return ""; }
    }

    /** form-encodes a map (in its own order) */
    static String form(Map<String, String> params) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : params.entrySet()) {
            if (sb.length() > 0) sb.append('&');
            sb.append(enc(e.getKey())).append('=').append(enc(e.getValue()));
        }
        return sb.toString();
    }

    static Response get(String url, Map<String, String> headers) throws IOException {
        return request("GET", url, headers, null, null);
    }

    static Response post(String url, Map<String, String> headers, String contentType, String body) throws IOException {
        return request("POST", url, headers, contentType, body);
    }

    private static Response request(String method, String url, Map<String, String> headers, String contentType,
                                    String body) throws IOException {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        try {
            h.setRequestMethod(method);
            h.setConnectTimeout(TIMEOUT_MS);
            h.setReadTimeout(TIMEOUT_MS);
            h.setRequestProperty("User-Agent", USER_AGENT);
            h.setRequestProperty("Accept", "application/json");
            if (headers != null) for (Map.Entry<String, String> e : headers.entrySet()) h.setRequestProperty(e.getKey(), e.getValue());
            if (body != null) {
                byte[] b = body.getBytes("UTF-8");
                h.setDoOutput(true);
                h.setFixedLengthStreamingMode(b.length);
                h.setRequestProperty("Content-Type", contentType);
                OutputStream os = h.getOutputStream();
                try { os.write(b); } finally { os.close(); }
            }
            int code = h.getResponseCode();
            InputStream in = code >= 400 ? h.getErrorStream() : h.getInputStream();
            String text = in == null ? "" : new String(readAll(in, MAX_BODY), "UTF-8");
            return new Response(code, text, h.getHeaderField("Retry-After"));
        } finally {
            h.disconnect();
        }
    }

    /**
     * Downloads an image to a file, following redirects by hand (the Cover Art Archive sends
     * you on to archive.org, sometimes across http/https, which HttpURLConnection won't follow).
     * Returns false on 404 and similar; throws on network trouble.
     */
    static boolean download(String url, File to, int maxBytes) throws IOException {
        for (int hop = 0; hop < 6; hop++) {
            HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
            try {
                h.setInstanceFollowRedirects(false);
                h.setConnectTimeout(TIMEOUT_MS);
                h.setReadTimeout(TIMEOUT_MS);
                h.setRequestProperty("User-Agent", USER_AGENT);
                int code = h.getResponseCode();
                if (code >= 300 && code < 400) {
                    String loc = h.getHeaderField("Location");
                    if (loc == null) return false;
                    url = new URL(new URL(url), loc).toString();
                    continue;
                }
                if (code != 200) return false;
                InputStream in = h.getInputStream();
                OutputStream out = new FileOutputStream(to);
                try {
                    byte[] buf = new byte[16384];
                    int n, total = 0;
                    while ((n = in.read(buf)) > 0) {
                        total += n;
                        if (total > maxBytes) throw new IOException("image too large");
                        out.write(buf, 0, n);
                    }
                } finally {
                    out.close();
                    in.close();
                }
                return true;
            } finally {
                h.disconnect();
            }
        }
        return false;
    }

    static byte[] readAll(InputStream in, int max) throws IOException {
        try {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                if (bo.size() + n > max) throw new IOException("response too large");
                bo.write(buf, 0, n);
            }
            return bo.toByteArray();
        } finally {
            in.close();
        }
    }
}
