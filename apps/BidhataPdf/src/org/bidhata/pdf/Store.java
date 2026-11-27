package org.bidhata.pdf;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Reading positions, the recent list and the reader's switches, all in one prefs file. */
final class Store {

    private static final String PREFS = "pdf";
    private static final String RECENT = "recent";
    private static final int MAX_RECENT = 15;

    static final String CURL = "curl";
    static final String NIGHT = "night";
    static final String FIT_WIDTH = "fit_width";
    static final String CROP = "crop";
    static final String ZOOM = "zoom_pct";

    private Store() { }

    static final class Recent {
        String key, title, uri;
        int page, count;
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static boolean flag(Context c, String name, boolean def) {
        return prefs(c).getBoolean(name, def);
    }

    static void setFlag(Context c, String name, boolean on) {
        prefs(c).edit().putBoolean(name, on).apply();
    }

    static int number(Context c, String name, int def) {
        return prefs(c).getInt(name, def);
    }

    static void setNumber(Context c, String name, int v) {
        prefs(c).edit().putInt(name, v).apply();
    }

    /** Zero-based page last shown for this document, 0 if never opened. */
    static int lastPage(Context c, String key) {
        return prefs(c).getInt("pos:" + key, 0);
    }

    /** Remembers the page and moves the document to the top of the recent list. */
    static synchronized void save(Context c, String key, String title, String uri, int page, int count) {
        List<Recent> list = recent(c);
        for (int i = list.size() - 1; i >= 0; i--) {
            if (list.get(i).key.equals(key)) list.remove(i);
        }
        Recent r = new Recent();
        r.key = key;
        r.title = title;
        r.uri = uri;
        r.page = page;
        r.count = count;
        list.add(0, r);
        JSONArray a = new JSONArray();
        try {
            for (int i = 0; i < list.size() && i < MAX_RECENT; i++) {
                Recent e = list.get(i);
                a.put(new JSONObject().put("k", e.key).put("t", e.title).put("u", e.uri)
                        .put("p", e.page).put("n", e.count));
            }
        } catch (JSONException ignored) { }
        prefs(c).edit().putInt("pos:" + key, page).putString(RECENT, a.toString()).apply();
    }

    static List<Recent> recent(Context c) {
        List<Recent> out = new ArrayList<Recent>();
        try {
            JSONArray a = new JSONArray(prefs(c).getString(RECENT, "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                Recent r = new Recent();
                r.key = o.getString("k");
                r.title = o.optString("t", "PDF");
                r.uri = o.getString("u");
                r.page = o.optInt("p", 0);
                r.count = o.optInt("n", 0);
                out.add(r);
            }
        } catch (JSONException ignored) { }
        return out;
    }
}
