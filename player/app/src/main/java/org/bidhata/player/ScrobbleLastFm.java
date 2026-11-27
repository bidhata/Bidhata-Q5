package org.bidhata.player;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Last.fm Scrobbling API 2.0 (https://www.last.fm/api/scrobbling): mobile session sign-in,
 * "now playing" and batched scrobbles. Every call is signed with the app's shared secret.
 * Background threads only.
 */
final class ScrobbleLastFm {
    private ScrobbleLastFm() { }

    private static final String URL = "https://ws.audioscrobbler.com/2.0/";
    /** Last.fm takes at most 50 scrobbles per request */
    static final int BATCH = 50;

    /** outcome of a submit, for the queue */
    enum Result { OK, RETRY_LATER, SIGNED_OUT, DROP }

    static final class AuthException extends Exception {
        AuthException(String m) { super(m); }
    }

    /** Signs in with name and password; returns {user name, session key}. The password is not kept. */
    static String[] signIn(String user, String password) throws IOException, AuthException {
        Map<String, String> p = new TreeMap<>();
        p.put("method", "auth.getMobileSession");
        p.put("username", user);
        p.put("password", password);
        JSONObject o = call(p);
        if (o == null) throw new IOException("no answer");
        if (o.has("error")) throw new AuthException(o.optString("message", "error " + o.optInt("error")));
        JSONObject s = o.optJSONObject("session");
        if (s == null || s.optString("key", "").isEmpty()) throw new AuthException("no session");
        return new String[] { s.optString("name", user), s.optString("key") };
    }

    /** Best effort; a failed "now playing" doesn't matter. Returns false when the session is gone. */
    static boolean nowPlaying(String sk, ScrobbleQueue.Listen l) {
        Map<String, String> p = new TreeMap<>();
        p.put("method", "track.updateNowPlaying");
        p.put("sk", sk);
        p.put("artist", l.artist);
        p.put("track", l.title);
        if (!l.album.isEmpty()) p.put("album", l.album);
        if (l.durationS > 0) p.put("duration", String.valueOf(l.durationS));
        try {
            JSONObject o = call(p);
            return o == null || o.optInt("error") != 9;
        } catch (IOException e) {
            return true;
        }
    }

    static Result scrobble(String sk, List<ScrobbleQueue.Listen> batch) {
        Map<String, String> p = new TreeMap<>();
        p.put("method", "track.scrobble");
        p.put("sk", sk);
        for (int i = 0; i < batch.size(); i++) {
            ScrobbleQueue.Listen l = batch.get(i);
            p.put("artist[" + i + "]", l.artist);
            p.put("track[" + i + "]", l.title);
            p.put("timestamp[" + i + "]", String.valueOf(l.startedAt));
            if (!l.album.isEmpty()) p.put("album[" + i + "]", l.album);
            if (l.durationS > 0) p.put("duration[" + i + "]", String.valueOf(l.durationS));
        }
        JSONObject o;
        try {
            o = call(p);
        } catch (IOException e) {
            return Result.RETRY_LATER;
        }
        if (o == null) return Result.RETRY_LATER;
        if (!o.has("error")) return Result.OK; // songs Last.fm "ignored" (e.g. too old) are done too
        switch (o.optInt("error")) {
            case 9:  // invalid session key: the user revoked access
                return Result.SIGNED_OUT;
            case 8: case 11: case 16: case 29:  // backend trouble or rate limit
            case 10: case 13: case 26:  // the app's key or secret is wrong or suspended: keep them for a fixed build
                return Result.RETRY_LATER;
            default:  // the request itself is bad; resending won't help
                return Result.DROP;
        }
    }

    /** Signed POST; returns the JSON answer (also for Last.fm errors), null if unreadable. */
    private static JSONObject call(Map<String, String> sorted) throws IOException {
        sorted.put("api_key", ScrobbleKeys.LASTFM_API_KEY);
        StringBuilder sig = new StringBuilder();
        for (Map.Entry<String, String> e : sorted.entrySet()) sig.append(e.getKey()).append(e.getValue());
        sig.append(ScrobbleKeys.LASTFM_API_SECRET);
        sorted.put("api_sig", md5(sig.toString()));
        sorted.put("format", "json"); // not part of the signature
        ToolsHttp.Response r = ToolsHttp.post(URL, null, "application/x-www-form-urlencoded; charset=UTF-8", ToolsHttp.form(sorted));
        if (r.code >= 500) return null;
        try { return new JSONObject(r.body); } catch (JSONException e) { return null; }
    }

    private static String md5(String s) {
        try {
            byte[] d = MessageDigest.getInstance("MD5").digest(s.getBytes("UTF-8"));
            StringBuilder hex = new StringBuilder();
            for (byte b : d) hex.append(String.format("%02x", b & 0xff));
            return hex.toString();
        } catch (NoSuchAlgorithmException | java.io.UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }
}
