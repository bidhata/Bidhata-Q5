package org.bidhata.launcher;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothA2dp;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothClass;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothProfile;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Process;
import android.util.Log;
import android.view.View;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.Switch;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Bluetooth: on/off, paired devices (tap to connect or disconnect, long-press to forget) and
 * new devices nearby (tap to pair). Codec and quality stay on the Sound page.
 */
public class BluetoothActivity extends Activity {

    private static final String TAG = "BidhataBT";

    private BluetoothAdapter bt;
    private BluetoothA2dp a2dp;
    private Switch power;
    private LinearLayout paired, found;
    private View scanRow;
    private final Map<String, BluetoothDevice> nearby = new LinkedHashMap<>();
    private boolean bound;

    static String summary(Context c) {
        BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
        if (a == null || !a.isEnabled()) return c.getString(R.string.state_off);
        if (a.getProfileConnectionState(BluetoothProfile.A2DP) == BluetoothProfile.STATE_CONNECTED) {
            return c.getString(R.string.bt_connected_short);
        }
        return c.getString(R.string.state_on);
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        bt = BluetoothAdapter.getDefaultAdapter();
        allowDiscovery();
        LinearLayout col = Rows.page(this);
        col.addView(Rows.title(this, getString(R.string.hub_bt)));
        power = Rows.toggle(this, getString(R.string.hub_bt));
        power.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton v, boolean on) {
                if (bt == null || on == bt.isEnabled()) return;
                if (on) bt.enable(); else bt.disable();
            }
        });
        col.addView(power);
        col.addView(Rows.heading(this, getString(R.string.bt_paired)));
        paired = column(col);
        col.addView(Rows.heading(this, getString(R.string.bt_new)));
        found = column(col);
        scanRow = Rows.row(this, getString(R.string.bt_scan), null, new View.OnClickListener() {
            @Override public void onClick(View v) { scan(); }
        });
        col.addView(scanRow);
        if (bt != null) {
            // the app context: the launcher process lives on, a page that closed early must not
            bt.getProfileProxy(getApplicationContext(), new BluetoothProfile.ServiceListener() {
                @Override public void onServiceConnected(int p, BluetoothProfile proxy) {
                    if (isDestroyed()) { bt.closeProfileProxy(BluetoothProfile.A2DP, proxy); return; }
                    a2dp = (BluetoothA2dp) proxy;
                    refresh();
                }
                @Override public void onServiceDisconnected(int p) { a2dp = null; }
            }, BluetoothProfile.A2DP);
        }
    }

    private LinearLayout column(LinearLayout parent) {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        parent.addView(l);
        return l;
    }

    /**
     * Android 6 only tells apps about newly found devices if they hold the location permission.
     * The launcher is a platform app, so it grants that to itself instead of asking the user.
     */
    private void allowDiscovery() {
        if (checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED) return;
        try {
            PackageManager.class.getMethod("grantRuntimePermission", String.class, String.class, android.os.UserHandle.class)
                    .invoke(getPackageManager(), getPackageName(), Manifest.permission.ACCESS_COARSE_LOCATION, Process.myUserHandle());
        } catch (Exception e) {
            Log.w(TAG, "could not grant location for discovery", e);
        }
    }

    private final BroadcastReceiver changes = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            if (BluetoothDevice.ACTION_FOUND.equals(i.getAction())) {
                BluetoothDevice d = i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                // nameless finds are mostly beacons and phones' background adverts: only keep
                // those if they say they are audio gear
                boolean named = d != null && d.getName() != null && !d.getName().isEmpty();
                if (d != null && d.getBondState() != BluetoothDevice.BOND_BONDED && (named || isAudioClass(d))) {
                    nearby.put(d.getAddress(), d);
                }
            }
            refresh();
        }
    };

    @Override
    protected void onResume() {
        super.onResume();
        IntentFilter f = new IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED);
        f.addAction(BluetoothDevice.ACTION_FOUND);
        f.addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED);
        f.addAction(BluetoothDevice.ACTION_NAME_CHANGED);
        f.addAction(BluetoothAdapter.ACTION_DISCOVERY_STARTED);
        f.addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED);
        f.addAction(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED);
        registerReceiver(changes, f);
        bound = true;
        refresh();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (bound) unregisterReceiver(changes);
        bound = false;
        if (bt != null && bt.isDiscovering()) bt.cancelDiscovery();
    }

    @Override
    protected void onDestroy() {
        if (bt != null && a2dp != null) bt.closeProfileProxy(BluetoothProfile.A2DP, a2dp);
        super.onDestroy();
    }

    private void scan() {
        if (bt == null || !bt.isEnabled()) return;
        nearby.clear();
        if (bt.isDiscovering()) bt.cancelDiscovery();
        bt.startDiscovery();
        refresh();
    }

    private void refresh() {
        boolean on = bt != null && bt.isEnabled();
        // still turning on: keep the switch on
        power.setChecked(on || (bt != null && bt.getState() == BluetoothAdapter.STATE_TURNING_ON));
        paired.removeAllViews();
        found.removeAllViews();
        scanRow.setVisibility(on ? View.VISIBLE : View.GONE);
        if (!on) return;

        java.util.Set<BluetoothDevice> bonded = bt.getBondedDevices();
        if (bonded == null) bonded = java.util.Collections.emptySet();
        for (final BluetoothDevice d : bonded) {
            final boolean audio = isAudio(d);
            int st = a2dp != null && audio ? a2dp.getConnectionState(d) : BluetoothProfile.STATE_DISCONNECTED;
            String sub = st == BluetoothProfile.STATE_CONNECTED ? getString(R.string.bt_connected)
                    : st == BluetoothProfile.STATE_CONNECTING ? getString(R.string.bt_connecting)
                    : audio ? getString(R.string.bt_tap_connect) : getString(R.string.wifi_saved);
            final boolean connected = st == BluetoothProfile.STATE_CONNECTED;
            View r = Rows.row(this, name(d), sub, new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (audio) a2dpCall(connected ? "disconnect" : "connect", d); // others: nothing to connect
                }
            });
            r.setOnLongClickListener(new View.OnLongClickListener() {
                @Override public boolean onLongClick(View v) { forget(d); return true; }
            });
            paired.addView(r);
        }
        if (paired.getChildCount() == 0) paired.addView(Rows.row(this, getString(R.string.bt_none_paired), null, null));

        for (final BluetoothDevice d : nearby.values()) {
            if (d.getBondState() == BluetoothDevice.BOND_BONDED) continue;
            String sub = d.getBondState() == BluetoothDevice.BOND_BONDING ? getString(R.string.bt_pairing) : getString(R.string.bt_tap_pair);
            found.addView(Rows.row(this, name(d), sub, new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (bt.isDiscovering()) bt.cancelDiscovery();
                    d.createBond();
                }
            }));
        }
        Rows.setSub(scanRow, bt.isDiscovering() ? getString(R.string.bt_scanning) : null);
    }

    private static String name(BluetoothDevice d) {
        String n = d.getName();
        return n != null && !n.isEmpty() ? n : d.getAddress();
    }

    private static boolean isAudio(BluetoothDevice d) {
        BluetoothClass c = d.getBluetoothClass();
        return c == null || c.getMajorDeviceClass() == BluetoothClass.Device.Major.AUDIO_VIDEO
                || c.hasService(BluetoothClass.Service.AUDIO) || c.hasService(BluetoothClass.Service.RENDER);
    }

    private static boolean isAudioClass(BluetoothDevice d) {
        BluetoothClass c = d.getBluetoothClass();
        return c != null && c.getMajorDeviceClass() == BluetoothClass.Device.Major.AUDIO_VIDEO;
    }

    /** connect/disconnect are hidden on Android 6 but are what Settings itself calls. */
    private void a2dpCall(String what, BluetoothDevice d) {
        if (a2dp == null) return;
        try {
            BluetoothA2dp.class.getMethod(what, BluetoothDevice.class).invoke(a2dp, d);
        } catch (Exception e) {
            Log.w(TAG, what + " failed", e);
        }
        refresh();
    }

    private void forget(final BluetoothDevice d) {
        new AlertDialog.Builder(this, R.style.Theme_Bidhata_Dialog)
                .setMessage(getString(R.string.wifi_forget_q, name(d)))
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.wifi_forget, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface di, int w) {
                        try {
                            BluetoothDevice.class.getMethod("removeBond").invoke(d);
                        } catch (Exception e) {
                            Log.w(TAG, "unpair failed", e);
                        }
                        refresh();
                    }
                }).show();
    }
}
