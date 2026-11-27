package org.bidhata.launcher;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.NetworkInfo;
import android.net.wifi.ScanResult;
import android.net.wifi.WifiConfiguration;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Switch;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Wi-Fi: on/off, the connected network, nearby networks; tap to connect, long-press to forget. */
public class WifiActivity extends Activity {

    private WifiManager wifi;
    private Switch power;
    private LinearLayout list;
    private boolean bound;

    /** One line for the hub: "Connected to Home" / "On" / "Off". */
    static String summary(Context c) {
        WifiManager w = (WifiManager) c.getSystemService(Context.WIFI_SERVICE);
        if (!w.isWifiEnabled()) return c.getString(R.string.state_off);
        String ssid = current(w);
        return ssid != null ? c.getString(R.string.wifi_connected_to, ssid) : c.getString(R.string.state_on);
    }

    private static String current(WifiManager w) {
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
        wifi = (WifiManager) getSystemService(WIFI_SERVICE);
        LinearLayout col = Rows.page(this);
        col.addView(Rows.title(this, getString(R.string.hub_wifi)));
        power = Rows.toggle(this, getString(R.string.hub_wifi));
        power.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton v, boolean on) {
                if (on != wifi.isWifiEnabled()) wifi.setWifiEnabled(on);
                refresh();
            }
        });
        col.addView(power);
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        col.addView(list);
    }

    private final BroadcastReceiver changes = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { refresh(); }
    };

    @Override
    protected void onResume() {
        super.onResume();
        IntentFilter f = new IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION);
        f.addAction(WifiManager.NETWORK_STATE_CHANGED_ACTION);
        f.addAction(WifiManager.WIFI_STATE_CHANGED_ACTION);
        registerReceiver(changes, f);
        bound = true;
        if (wifi.isWifiEnabled()) wifi.startScan();
        refresh();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (bound) unregisterReceiver(changes);
        bound = false;
    }

    private void refresh() {
        int ws = wifi.getWifiState();
        boolean on = ws == WifiManager.WIFI_STATE_ENABLED;
        // still turning on: keep the switch on, there is just nothing to list yet
        power.setChecked(on || ws == WifiManager.WIFI_STATE_ENABLING);
        list.removeAllViews();
        if (!on) return;

        // strongest entry per network name; hidden networks (no name) are left out
        Map<String, ScanResult> best = new HashMap<>();
        List<ScanResult> scan = wifi.getScanResults();
        if (scan != null) {
            for (ScanResult r : scan) {
                if (r.SSID == null || r.SSID.isEmpty()) continue;
                ScanResult have = best.get(r.SSID);
                if (have == null || r.level > have.level) best.put(r.SSID, r);
            }
        }
        List<ScanResult> nets = new ArrayList<>(best.values());
        Collections.sort(nets, new Comparator<ScanResult>() {
            @Override public int compare(ScanResult a, ScanResult b) { return b.level - a.level; }
        });
        final String now = current(wifi);
        NetworkInfo.DetailedState st = WifiInfo.getDetailedStateOf(wifi.getConnectionInfo().getSupplicantState());

        if (now != null) {
            list.addView(Rows.heading(this, getString(R.string.wifi_connected)));
            list.addView(entry(now, describe(best.get(now), true, st), best.get(now)));
        }
        list.addView(Rows.heading(this, getString(R.string.wifi_nearby)));
        int shown = 0;
        for (ScanResult r : nets) {
            if (r.SSID.equals(now)) continue;
            list.addView(entry(r.SSID, describe(r, false, null), r));
            shown++;
        }
        if (shown == 0) list.addView(Rows.row(this, getString(R.string.wifi_scanning), null, null));
    }

    private String describe(ScanResult r, boolean connected, NetworkInfo.DetailedState st) {
        StringBuilder s = new StringBuilder();
        if (connected) s.append(getString(R.string.wifi_connected));
        else if (saved(r == null ? null : r.SSID) != null) s.append(getString(R.string.wifi_saved));
        if (r != null) {
            if (s.length() > 0) s.append(" · ");
            int bars = WifiManager.calculateSignalLevel(r.level, 4) + 1;
            s.append(getString(R.string.wifi_signal, bars));
            if (secure(r) != Sec.OPEN) s.append(" · ").append(getString(R.string.wifi_secured));
        }
        return s.toString();
    }

    private View entry(final String ssid, String sub, final ScanResult r) {
        View row = Rows.row(this, ssid, sub, new View.OnClickListener() {
            @Override public void onClick(View v) { connect(ssid, r); }
        });
        row.setOnLongClickListener(new View.OnLongClickListener() {
            @Override public boolean onLongClick(View v) { forget(ssid, r); return true; }
        });
        return row;
    }

    private enum Sec { OPEN, WEP, PSK, EAP }

    private static Sec secure(ScanResult r) {
        if (r == null) return Sec.OPEN;
        String c = r.capabilities;
        if (c.contains("EAP")) return Sec.EAP;
        if (c.contains("PSK")) return Sec.PSK;
        if (c.contains("WEP")) return Sec.WEP;
        return Sec.OPEN;
    }

    private WifiConfiguration saved(String ssid) {
        if (ssid == null) return null;
        List<WifiConfiguration> all = wifi.getConfiguredNetworks();
        if (all == null) return null;
        for (WifiConfiguration c : all) if (ssid.equals(unquote(c.SSID))) return c;
        return null;
    }

    private void connect(final String ssid, final ScanResult r) {
        WifiConfiguration known = saved(ssid);
        if (known != null) {
            wifi.enableNetwork(known.networkId, true);
            wifi.reconnect();
            return;
        }
        final Sec sec = secure(r);
        if (sec == Sec.EAP) {
            // enterprise logins need certificates and identities: Android's own screen does that well
            startActivity(new Intent(android.provider.Settings.ACTION_WIFI_SETTINGS).setPackage("com.android.settings"));
            return;
        }
        if (sec == Sec.OPEN) {
            join(ssid, sec, null);
            return;
        }
        final EditText pass = new EditText(this);
        pass.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        pass.setHint(R.string.wifi_password);
        new AlertDialog.Builder(this, R.style.Theme_Bidhata_Dialog)
                .setTitle(ssid).setView(pass)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.wifi_connect, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) { join(ssid, sec, pass.getText().toString()); }
                }).show();
    }

    private void join(String ssid, Sec sec, String password) {
        WifiConfiguration c = new WifiConfiguration();
        c.SSID = "\"" + ssid + "\"";
        if (sec == Sec.PSK) {
            // 64 hex digits is the raw key itself; anything else is a passphrase and gets quoted
            c.preSharedKey = password.matches("[0-9A-Fa-f]{64}") ? password : "\"" + password + "\"";
        } else if (sec == Sec.WEP) {
            c.allowedKeyManagement.set(WifiConfiguration.KeyMgmt.NONE);
            c.allowedAuthAlgorithms.set(WifiConfiguration.AuthAlgorithm.OPEN);
            c.allowedAuthAlgorithms.set(WifiConfiguration.AuthAlgorithm.SHARED);
            boolean hex = password.matches("[0-9A-Fa-f]{10}|[0-9A-Fa-f]{26}");
            c.wepKeys[0] = hex ? password : "\"" + password + "\"";
            c.wepTxKeyIndex = 0;
        } else {
            c.allowedKeyManagement.set(WifiConfiguration.KeyMgmt.NONE);
        }
        int id = wifi.addNetwork(c);
        if (id == -1) {
            android.widget.Toast.makeText(this, R.string.wifi_failed, android.widget.Toast.LENGTH_LONG).show();
            return;
        }
        wifi.saveConfiguration();
        wifi.enableNetwork(id, true);
        wifi.reconnect();
    }

    private void forget(final String ssid, final ScanResult r) {
        final WifiConfiguration c = saved(ssid);
        if (c == null) return;
        AlertDialog.Builder b = new AlertDialog.Builder(this, R.style.Theme_Bidhata_Dialog)
                .setMessage(getString(R.string.wifi_forget_q, ssid))
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.wifi_forget, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        if (remove(c)) refresh();
                    }
                });
        if (r != null && secure(r) != Sec.OPEN && secure(r) != Sec.EAP) {
            // a mistyped password: forget the saved one, then ask again
            b.setNeutralButton(R.string.wifi_change_password, new DialogInterface.OnClickListener() {
                @Override public void onClick(DialogInterface d, int w) {
                    if (remove(c)) connect(ssid, r);
                }
            });
        }
        b.show().setCanceledOnTouchOutside(true);
    }

    private boolean remove(WifiConfiguration c) {
        if (!wifi.removeNetwork(c.networkId)) {
            android.widget.Toast.makeText(this, R.string.wifi_forget_failed, android.widget.Toast.LENGTH_LONG).show();
            return false;
        }
        wifi.saveConfiguration();
        return true;
    }
}
