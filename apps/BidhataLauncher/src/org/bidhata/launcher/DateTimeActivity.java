package org.bidhata.launcher;

import android.app.Activity;
import android.app.AlarmManager;
import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.app.TimePickerDialog;
import android.content.BroadcastReceiver;
import android.content.ContentResolver;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Bundle;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextWatcher;
import android.text.format.DateFormat;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.CompoundButton;
import android.widget.DatePicker;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.Switch;
import android.widget.TimePicker;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Date & time. The player has no mobile network, so "automatic" means time from the internet
 * (Wi-Fi); the time zone is always picked by hand.
 */
public class DateTimeActivity extends Activity {

    // old spellings the zone database keeps next to the current ones (Calcutta beside Kolkata)
    private static final java.util.Set<String> OLD_NAMES = new java.util.HashSet<>(java.util.Arrays.asList(
            "Asia/Calcutta", "Asia/Katmandu", "Asia/Saigon", "Asia/Rangoon", "Asia/Dacca", "Asia/Thimbu",
            "Asia/Ulan_Bator", "Asia/Ujung_Pandang", "Asia/Chungking", "Asia/Macao", "Asia/Tel_Aviv",
            "Asia/Ashkhabad", "Europe/Kiev", "Atlantic/Faeroe", "Pacific/Truk", "Pacific/Ponape",
            "Pacific/Yap", "Pacific/Samoa", "Pacific/Johnston", "Africa/Asmera", "Africa/Timbuktu",
            "America/Godthab", "America/Buenos_Aires", "America/Catamarca", "America/Cordoba",
            "America/Jujuy", "America/Mendoza", "America/Indianapolis", "America/Louisville",
            "America/Fort_Wayne", "America/Knox_IN", "America/Porto_Acre", "America/Rosario",
            "America/Ensenada", "America/Shiprock", "America/Virgin", "America/Atka",
            "Australia/ACT", "Australia/Canberra", "Australia/NSW", "Australia/North", "Australia/Queensland",
            "Australia/South", "Australia/Tasmania", "Australia/Victoria", "Australia/West",
            "Australia/Yancowinna", "Australia/LHI", "Antarctica/South_Pole"));

    private Switch auto, h24;
    private View date, time, zone;
    private boolean bound;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        final ContentResolver cr = getContentResolver();
        LinearLayout col = Rows.page(this);
        col.addView(Rows.title(this, getString(R.string.hub_date)));

        auto = Rows.toggle(this, getString(R.string.dt_auto));
        auto.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton v, boolean on) {
                Settings.Global.putInt(cr, Settings.Global.AUTO_TIME, on ? 1 : 0);
                refresh();
            }
        });
        col.addView(auto);
        date = Rows.row(this, getString(R.string.dt_date), null, new View.OnClickListener() {
            @Override public void onClick(View v) { pickDate(); }
        });
        col.addView(date);
        time = Rows.row(this, getString(R.string.dt_time), null, new View.OnClickListener() {
            @Override public void onClick(View v) { pickTime(); }
        });
        col.addView(time);
        zone = Rows.row(this, getString(R.string.dt_zone), null, new View.OnClickListener() {
            @Override public void onClick(View v) { pickZone(); }
        });
        col.addView(zone);
        h24 = Rows.toggle(this, getString(R.string.dt_24h));
        h24.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton v, boolean on) {
                set24h(DateTimeActivity.this, on);
                refresh();
            }
        });
        col.addView(h24);
    }

    /** 12/24-hour clock; the setup wizard uses this too. */
    static void set24h(Context c, boolean on) {
        if (on == DateFormat.is24HourFormat(c)) return;
        Settings.System.putString(c.getContentResolver(), Settings.System.TIME_12_24, on ? "24" : "12");
        // tell the status bar and lock screen clocks, as Settings does
        Intent i = new Intent(Intent.ACTION_TIME_CHANGED);
        i.putExtra("android.intent.extra.TIME_PREF_24_HOUR_FORMAT", on);
        c.sendBroadcast(i);
    }

    private final BroadcastReceiver ticks = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { refresh(); }
    };

    @Override
    protected void onResume() {
        super.onResume();
        IntentFilter f = new IntentFilter(Intent.ACTION_TIME_TICK);
        f.addAction(Intent.ACTION_TIME_CHANGED);
        f.addAction(Intent.ACTION_TIMEZONE_CHANGED);
        registerReceiver(ticks, f);
        bound = true;
        refresh();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (bound) unregisterReceiver(ticks);
        bound = false;
    }

    private boolean isAuto() {
        return Settings.Global.getInt(getContentResolver(), Settings.Global.AUTO_TIME, 1) == 1;
    }

    private void refresh() {
        boolean a = isAuto();
        auto.setChecked(a);
        h24.setChecked(DateFormat.is24HourFormat(this));
        Date now = new Date();
        Rows.setSub(date, DateFormat.getLongDateFormat(this).format(now));
        Rows.setSub(time, DateFormat.getTimeFormat(this).format(now));
        // with automatic time on, the clock rows only show; they can't be changed
        date.setEnabled(!a);
        time.setEnabled(!a);
        date.setAlpha(a ? 0.5f : 1f);
        time.setAlpha(a ? 0.5f : 1f);
        Rows.setSub(zone, zoneName(TimeZone.getDefault()));
    }

    private void pickDate() {
        final Calendar c = Calendar.getInstance();
        new DatePickerDialog(this, R.style.Theme_Bidhata_Dialog, new DatePickerDialog.OnDateSetListener() {
            @Override public void onDateSet(DatePicker v, int y, int m, int d) {
                Calendar n = Calendar.getInstance();
                n.set(y, m, d);
                setClock(n);
            }
        }, c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH)).show();
    }

    private void pickTime() {
        final Calendar c = Calendar.getInstance();
        new TimePickerDialog(this, R.style.Theme_Bidhata_Dialog, new TimePickerDialog.OnTimeSetListener() {
            @Override public void onTimeSet(TimePicker v, int h, int m) {
                Calendar n = Calendar.getInstance();
                n.set(Calendar.HOUR_OF_DAY, h);
                n.set(Calendar.MINUTE, m);
                n.set(Calendar.SECOND, 0);
                setClock(n);
            }
        }, c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE), DateFormat.is24HourFormat(this)).show();
    }

    /** SET_TIME is a system permission; the launcher has it as a platform app. */
    private void setClock(Calendar c) {
        ((AlarmManager) getSystemService(ALARM_SERVICE)).setTime(c.getTimeInMillis());
        refresh();
    }

    private static String offset(TimeZone tz) {
        int min = tz.getOffset(System.currentTimeMillis()) / 60000;
        return String.format(Locale.US, "GMT%c%02d:%02d", min < 0 ? '-' : '+', Math.abs(min) / 60, Math.abs(min) % 60);
    }

    static String zoneName(TimeZone tz) {
        String id = tz.getID();
        String city = id.substring(id.lastIndexOf('/') + 1).replace('_', ' ');
        return offset(tz) + " · " + city;
    }

    /** All Region/City zones, west to east. */
    static List<TimeZone> zones() {
        final List<TimeZone> all = new ArrayList<>();
        for (String id : TimeZone.getAvailableIDs()) {
            if (!id.matches("(Africa|America|Antarctica|Asia|Atlantic|Australia|Europe|Indian|Pacific)/[^/]+")) continue;
            if (OLD_NAMES.contains(id)) continue;
            all.add(TimeZone.getTimeZone(id));
        }
        final long now = System.currentTimeMillis();
        Collections.sort(all, new Comparator<TimeZone>() {
            @Override public int compare(TimeZone a, TimeZone b) {
                int d = a.getOffset(now) - b.getOffset(now);
                return d != 0 ? d : a.getID().compareTo(b.getID());
            }
        });
        return all;
    }

    /** The zone list with a filter box (type "kol" for Kolkata). */
    private void pickZone() {
        final List<TimeZone> all = zones();
        final List<TimeZone> shown = new ArrayList<>(all);
        final ArrayAdapter<String> ad = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1);
        for (TimeZone tz : shown) ad.add(zoneName(tz));

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        final EditText find = new EditText(this);
        find.setHint(R.string.dt_zone_find);
        find.setSingleLine(true);
        box.addView(find);
        ListView lv = new ListView(this);
        lv.setAdapter(ad);
        box.addView(lv, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Rows.dp(this, 360)));
        // start at the current zone
        int cur = shown.indexOf(TimeZone.getDefault());
        if (cur > 2) lv.setSelection(cur - 2);

        final AlertDialog d = new AlertDialog.Builder(this, R.style.Theme_Bidhata_Dialog)
                .setTitle(R.string.dt_zone).setView(box)
                .setNegativeButton(android.R.string.cancel, null).create();
        find.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(Editable s) {
                String q = s.toString().trim().toLowerCase(Locale.ROOT).replace(' ', '_');
                shown.clear();
                ad.clear();
                for (TimeZone tz : all) {
                    if (q.isEmpty() || tz.getID().toLowerCase(Locale.ROOT).contains(q)) {
                        shown.add(tz);
                        ad.add(zoneName(tz));
                    }
                }
            }
        });
        lv.setOnItemClickListener(new android.widget.AdapterView.OnItemClickListener() {
            @Override public void onItemClick(android.widget.AdapterView<?> p, View v, int pos, long id) {
                ((AlarmManager) getSystemService(ALARM_SERVICE)).setTimeZone(shown.get(pos).getID());
                d.dismiss();
                refresh();
            }
        });
        d.show();
    }
}
