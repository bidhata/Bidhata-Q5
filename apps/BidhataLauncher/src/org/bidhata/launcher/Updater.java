package org.bidhata.launcher;

import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.os.StatFs;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;

/**
 * One-tap updates from the project's GitHub Releases. Only ever on a tap (no background checks).
 * The update zip is downloaded into the launcher's private storage (other apps can't swap it),
 * checked against the release's SHA256SUMS, and handed to the root helper, which writes a TWRP
 * script ("install, then reboot") and restarts into TWRP. If the install fails, TWRP stops there
 * and stays open, so nothing reboots into a half-written system.
 */
final class Updater {

    static final String API = "https://api.github.com/repos/bidhata/Bidhata-Q5/releases/latest";
    static final int MIN_BATTERY = 40;
    static final long SPACE_MARGIN = 200L * 1024 * 1024;

    static final class Release {
        String tag, version, notesUrl, zipUrl, zipName, sumsUrl;
        long zipSize;
    }

    interface Progress { void at(long done, long total); }

    private Updater() { }

    /** "0.4.8" from ro.bidhata.version ("Bidhata-Q5-0.4.8"). */
    static String installed() {
        try {
            Class<?> sp = Class.forName("android.os.SystemProperties");
            String v = (String) sp.getMethod("get", String.class, String.class).invoke(null, "ro.bidhata.version", "");
            int i = v.lastIndexOf('-');
            return i >= 0 ? v.substring(i + 1) : v;
        } catch (Exception e) {
            return "";
        }
    }

    /** Positive when a is newer than b ("0.5.0" vs "0.4.8"). Non-numbers count as 0. */
    static int compare(String a, String b) {
        String[] x = a.split("[^0-9]+"), y = b.split("[^0-9]+");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int p = i < x.length && !x[i].isEmpty() ? Integer.parseInt(x[i]) : 0;
            int q = i < y.length && !y[i].isEmpty() ? Integer.parseInt(y[i]) : 0;
            if (p != q) return p - q;
        }
        return 0;
    }

    /** Asks GitHub for the latest release. Call off the main thread. */
    static Release latest() throws Exception {
        JSONObject r = new JSONObject(read(API, 64 * 1024));
        Release rel = new Release();
        rel.tag = r.getString("tag_name");
        rel.version = rel.tag.startsWith("v") ? rel.tag.substring(1) : rel.tag;
        rel.notesUrl = r.optString("html_url");
        JSONArray assets = r.getJSONArray("assets");
        for (int i = 0; i < assets.length(); i++) {
            JSONObject a = assets.getJSONObject(i);
            String name = a.getString("name");
            if (name.endsWith("-update.zip")) {
                rel.zipName = name;
                rel.zipUrl = a.getString("browser_download_url");
                rel.zipSize = a.getLong("size");
            } else if (name.equals("SHA256SUMS")) {
                rel.sumsUrl = a.getString("browser_download_url");
            }
        }
        if (rel.zipUrl == null || rel.sumsUrl == null) throw new Exception("this release has no update zip");
        return rel;
    }

    /** Why an install can't start now, or null when it can. */
    static String blocker(Context c, Release rel) {
        Intent b = c.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (b != null) {
            int level = b.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) * 100
                    / Math.max(1, b.getIntExtra(BatteryManager.EXTRA_SCALE, 100));
            boolean plugged = b.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0;
            if (level < MIN_BATTERY && !plugged) {
                return c.getString(R.string.ota_battery, MIN_BATTERY);
            }
        }
        StatFs fs = new StatFs(c.getFilesDir().getPath());
        if (fs.getAvailableBytes() < rel.zipSize + SPACE_MARGIN) {
            return c.getString(R.string.ota_space, (rel.zipSize + SPACE_MARGIN) / (1024 * 1024));
        }
        return null;
    }

    static File zipFile(Context c) {
        return new File(c.getFilesDir(), "update.zip");
    }

    /** Downloads and verifies. Throws with a readable message on any problem; deletes a bad file. */
    static void download(Context c, Release rel, Progress p) throws Exception {
        String sums = read(rel.sumsUrl, 16 * 1024);
        String want = null;
        for (String line : sums.split("\n")) {
            String[] f = line.trim().split("\\s+");
            if (f.length == 2 && f[1].replace("./", "").replace("*", "").equals(rel.zipName)) want = f[0].toLowerCase();
        }
        if (want == null) throw new Exception("SHA256SUMS does not list " + rel.zipName);
        File out = zipFile(c);
        File part = new File(c.getFilesDir(), "update.zip.part");
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        HttpURLConnection h = open(rel.zipUrl);
        try {
            InputStream in = h.getInputStream();
            FileOutputStream o = new FileOutputStream(part);
            try {
                byte[] buf = new byte[64 * 1024];
                long done = 0, total = rel.zipSize;
                int n;
                while ((n = in.read(buf)) > 0) {
                    o.write(buf, 0, n);
                    md.update(buf, 0, n);
                    done += n;
                    if (p != null) p.at(done, total);
                }
            } finally {
                o.close();
                in.close();
            }
        } finally {
            h.disconnect();
        }
        StringBuilder got = new StringBuilder();
        for (byte b : md.digest()) got.append(String.format("%02x", b));
        if (!got.toString().equals(want)) {
            part.delete();
            throw new Exception("the download did not match its checksum; try again");
        }
        if (!part.renameTo(out)) throw new Exception("could not save the update");
        // stays private to the launcher: TWRP runs as root and reads it from /data directly
    }

    /** Hands over to the root helper: TWRP script + restart. Only after download() succeeded. */
    static void install() {
        Root.request("ota:install");
    }

    /** After an update (or a cancelled one), the 350 MB zip has no reason to stay. */
    static void cleanup(Context c) {
        zipFile(c).delete();
        new File(c.getFilesDir(), "update.zip.part").delete();
    }

    private static HttpURLConnection open(String url) throws Exception {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(15000);
        h.setReadTimeout(30000);
        h.setRequestProperty("User-Agent", "Bidhata-Q5-updater");
        h.setRequestProperty("Accept", "application/vnd.github+json");
        h.setInstanceFollowRedirects(true);
        int code = h.getResponseCode();
        if (code != 200) {
            h.disconnect();
            throw new Exception("GitHub answered " + code);
        }
        return h;
    }

    private static String read(String url, int max) throws Exception {
        HttpURLConnection h = open(url);
        try {
            InputStream in = h.getInputStream();
            byte[] b = new byte[max];
            int n = 0, r;
            while (n < max && (r = in.read(b, n, max - n)) > 0) n += r;
            return new String(b, 0, n, "UTF-8");
        } finally {
            h.disconnect();
        }
    }
}
