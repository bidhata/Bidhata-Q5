package org.bidhata.player;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * ListenBrainz API (https://listenbrainz.readthedocs.io): a personal user token, "playing_now"
 * when a song starts, "single" or "import" listens afterwards. Background threads only.
 */
final class ScrobbleListenBrainz {
    private ScrobbleListenBrainz() { }

    private static final String API = "https://api.listenbrainz.org/1/";
    static final int BATCH = 100;

    /** Checks a token; returns the user name, or null when ListenBrainz says the token is wrong. */
    static String validate(String token) throws IOException {
        ToolsHttp.Response r = ToolsHttp.get(API + "validate-token", auth(token));
        if (r.code >= 500 || r.code == 429) throw new IOException("ListenBrainz " + r.code);
        try {
            JSONObject o = new JSONObject(r.body);
            return o.optBoolean("valid") ? o.optString("user_name", "") : null;
        } catch (JSONException e) {
            throw new IOException("ListenBrainz: unreadable answer");
        }
    }

    /** Best effort. Returns false when the token was refused. */
    static boolean nowPlaying(String token, ScrobbleQueue.Listen l) {
        try {
            return submit(token, "playing_now", Collections.singletonList(l)) != ScrobbleLastFm.Result.SIGNED_OUT;
        } catch (JSONException e) {
            return true;
        }
    }

    static ScrobbleLastFm.Result listens(String token, List<ScrobbleQueue.Listen> batch) {
        try {
            return submit(token, batch.size() == 1 ? "single" : "import", batch);
        } catch (JSONException e) {
            return ScrobbleLastFm.Result.DROP;
        }
    }

    private static ScrobbleLastFm.Result submit(String token, String type, List<ScrobbleQueue.Listen> batch) throws JSONException {
        JSONArray payload = new JSONArray();
        for (ScrobbleQueue.Listen l : batch) {
            JSONObject info = new JSONObject()
                    .put("media_player", "Bidhata Player")
                    .put("submission_client", "Bidhata Player")
                    .put("submission_client_version", "0.1");
            if (l.durationS > 0) info.put("duration_ms", l.durationS * 1000);
            JSONObject meta = new JSONObject().put("artist_name", l.artist).put("track_name", l.title).put("additional_info", info);
            if (!l.album.isEmpty()) meta.put("release_name", l.album);
            JSONObject listen = new JSONObject().put("track_metadata", meta);
            if (!"playing_now".equals(type)) listen.put("listened_at", l.startedAt);
            payload.put(listen);
        }
        String body = new JSONObject().put("listen_type", type).put("payload", payload).toString();
        ToolsHttp.Response r;
        try {
            r = ToolsHttp.post(API + "submit-listens", auth(token), "application/json", body);
        } catch (IOException e) {
            return ScrobbleLastFm.Result.RETRY_LATER;
        }
        if (r.ok()) return ScrobbleLastFm.Result.OK;
        if (r.code == 401) return ScrobbleLastFm.Result.SIGNED_OUT;
        if (r.code == 429 || r.code >= 500) return ScrobbleLastFm.Result.RETRY_LATER;
        return ScrobbleLastFm.Result.DROP;
    }

    private static Map<String, String> auth(String token) {
        return Collections.singletonMap("Authorization", "Token " + token);
    }
}
