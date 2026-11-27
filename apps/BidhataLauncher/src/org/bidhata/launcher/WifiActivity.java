package org.bidhata.launcher;

import android.app.Activity;
import android.content.Context;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Bundle;
import android.widget.LinearLayout;

/** Wi-Fi: on/off, the connected network, nearby networks (the list itself is WifiList). */
public class WifiActivity extends Activity {

    private WifiList nets;

    /** One line for the hub: "Connected to Home" / "On" / "Off". */
    static String summary(Context c) {
        WifiManager w = (WifiManager) c.getSystemService(Context.WIFI_SERVICE);
        if (!w.isWifiEnabled()) return c.getString(R.string.state_off);
        String ssid = current(w);
        return ssid != null ? c.getString(R.string.wifi_connected_to, ssid) : c.getString(R.string.state_on);
    }

    static String current(WifiManager w) {
        WifiInfo i = w.getConnectionInfo();
        if (i == null || i.getNetworkId() == -1) return null;
        return unquote(i.getSSID());
    }

    static String unquote(String s) {
        return s != null && s.length() >= 2 && s.startsWith("\"") && s.endsWith("\"") ? s.substring(1, s.length() - 1) : s;
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout col = Rows.page(this);
        col.addView(Rows.title(this, getString(R.string.hub_wifi)));
        nets = new WifiList(this, col);
    }

    @Override
    protected void onResume() {
        super.onResume();
        nets.resume();
    }

    @Override
    protected void onPause() {
        super.onPause();
        nets.pause();
    }
}
