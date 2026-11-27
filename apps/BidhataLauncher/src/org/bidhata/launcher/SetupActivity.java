package org.bidhata.launcher;

import android.app.Activity;
import android.app.AlarmManager;
import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputFilter;
import android.text.TextWatcher;
import android.text.format.DateFormat;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/**
 * First-boot setup: welcome, time zone, Wi-Fi, boot screen name, done. Started by HomeActivity
 * while Setup.needed() (see Setup for when that is), and from About as "Run setup again".
 *
 * Every page has an on-screen way back and forward, since the Q5 may have no Back key. The
 * Home key clears this activity (Home is the task root); Home then starts it again on the same
 * page until setup is finished or skipped.
 */
public class SetupActivity extends Activity {

    static final String EXTRA_AGAIN = "again";

    private static final int WELCOME = 0, ZONE = 1, WIFI = 2, NAME = 3, DONE = 4, PAGES = 5;

    private boolean again, resumed;
    private int page;
    private LinearLayout header, dots;
    private FrameLayout body;
    private TextView left, next;
    private WifiList wifi;
    private EditText name;
    private String newName;   // being built in the background; current() still has the old one

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        again = getIntent().getBooleanExtra(EXTRA_AGAIN, false);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(16), dp(16), dp(12));
        header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        root.addView(header, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(56)));
        body = new FrameLayout(this);
        root.addView(body, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        root.addView(footer());
        setContentView(root);

        show(again ? WELCOME : Math.max(WELCOME, Math.min(Setup.page, DONE)));
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        if (wifi != null) wifi.resume();
    }

    @Override
    protected void onPause() {
        super.onPause();
        resumed = false;
        if (wifi != null) wifi.pause();
    }

    @Override
    public void onBackPressed() {
        // first-boot setup can't be backed out of; the first page has its own Skip
        if (page > WELCOME) show(page - 1);
        else if (again) finish();
    }

    private int dp(float v) { return Rows.dp(this, v); }

    // ---- frame --------------------------------------------------------------------------------

    private View footer() {
        LinearLayout f = new LinearLayout(this);
        f.setOrientation(LinearLayout.HORIZONTAL);
        f.setGravity(Gravity.CENTER_VERTICAL);
        f.setPadding(0, dp(8), 0, 0);

        TypedValue tv = new TypedValue();
        getTheme().resolveAttribute(android.R.attr.selectableItemBackground, tv, true);
        left = new TextView(this);
        left.setTextColor(getColor(R.color.text_dim));
        left.setTextSize(15);
        left.setGravity(Gravity.CENTER_VERTICAL);
        left.setPadding(dp(8), 0, dp(8), 0);
        left.setBackgroundResource(tv.resourceId);
        left.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { skip(); }
        });
        f.addView(left, new LinearLayout.LayoutParams(0, dp(44), 1f));

        dots = new LinearLayout(this);
        dots.setOrientation(LinearLayout.HORIZONTAL);
        dots.setGravity(Gravity.CENTER);
        for (int i = 0; i < PAGES; i++) {
            View d = new View(this);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(7), dp(7));
            lp.leftMargin = lp.rightMargin = dp(3);
            dots.addView(d, lp);
        }
        f.addView(dots, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // the right half holds the Next pill, right-aligned; equal halves keep the dots centred
        FrameLayout right = new FrameLayout(this);
        next = new TextView(this);
        next.setTextColor(getColor(R.color.bg));
        next.setTextSize(15);
        next.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        next.setGravity(Gravity.CENTER);
        next.setPadding(dp(22), 0, dp(22), 0);
        GradientDrawable pill = new GradientDrawable();
        pill.setColor(getColor(R.color.accent));
        pill.setCornerRadius(dp(22));
        next.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x33000000), pill, null));
        next.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { forward(); }
        });
        right.addView(next, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44), Gravity.END | Gravity.CENTER_VERTICAL));
        f.addView(right, new LinearLayout.LayoutParams(0, dp(44), 1f));
        return f;
    }

    private void header(CharSequence title) {
        header.removeAllViews();
        if (page > WELCOME) {
            ImageButton back = new ImageButton(this);
            back.setImageResource(R.drawable.ic_back);
            TypedValue tv = new TypedValue();
            getTheme().resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true);
            back.setBackgroundResource(tv.resourceId);
            back.setContentDescription(getString(R.string.back));
            back.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { show(page - 1); }
            });
            header.addView(back, new LinearLayout.LayoutParams(dp(48), dp(48)));
        }
        TextView t = new TextView(this);
        t.setText(title);
        t.setTextColor(getColor(R.color.text));
        t.setTextSize(26);
        t.setTypeface(Typeface.SERIF);
        t.setPadding(page > WELCOME ? dp(4) : 0, 0, 0, 0);
        header.addView(t);
    }

    private void show(int p) {
        hideKeyboard();
        if (wifi != null) {
            wifi.pause();
            wifi = null;
        }
        name = null;
        page = p;
        if (!again) Setup.page = p;
        body.removeAllViews();

        switch (p) {
            case WELCOME: welcome(); break;
            case ZONE: zone(); break;
            case WIFI: wifiPage(); break;
            case NAME: namePage(); break;
            default: done(); break;
        }

        for (int i = 0; i < PAGES; i++) {
            GradientDrawable d = new GradientDrawable();
            d.setShape(GradientDrawable.OVAL);
            if (i == p) d.setColor(getColor(R.color.accent));
            else d.setStroke(dp(1), getColor(R.color.text_dim));
            dots.getChildAt(i).setBackground(d);
        }
        left.setText(p == WELCOME ? (again ? R.string.setup_close : R.string.setup_skip_all) : R.string.setup_skip);
        left.setVisibility(p == DONE ? View.INVISIBLE : View.VISIBLE);
        next.setText(p == DONE ? R.string.setup_start : R.string.setup_next);

        body.setAlpha(0f);
        body.animate().alpha(1f).setDuration(180).start();
    }

    private void forward() {
        if (page == NAME) applyName();
        if (page == DONE) {
            finishSetup();
            return;
        }
        show(page + 1);
    }

    private void skip() {
        if (page == WELCOME) {
            if (!again) Setup.done(this);
            finish();
            return;
        }
        show(page + 1);
    }

    private void finishSetup() {
        Setup.done(this);
        finish();   // HomeActivity is right underneath
    }

    private void hideKeyboard() {
        View f = getCurrentFocus();
        if (f != null) {
            ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(f.getWindowToken(), 0);
        }
    }

    private TextView line(CharSequence s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextColor(getColor(R.color.text_dim));
        t.setTextSize(14);
        t.setLineSpacing(0, 1.15f);
        t.setPadding(dp(4), dp(4), dp(4), dp(8));
        return t;
    }

    private LinearLayout scrollingColumn() {
        ScrollView sv = new ScrollView(this);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(0, 0, 0, dp(12));
        sv.addView(col);
        body.addView(sv);
        return col;
    }

    // ---- pages --------------------------------------------------------------------------------

    private void welcome() {
        header(getString(R.string.setup_welcome));
        LinearLayout col = scrollingColumn();
        TextView brand = new TextView(this);
        brand.setText("Bidhata-Q5");
        brand.setTextColor(getColor(R.color.accent));
        brand.setTextSize(34);
        brand.setTypeface(Typeface.SERIF);
        brand.setPadding(dp(4), dp(36), 0, 0);
        col.addView(brand);
        TextView tag = line(getString(R.string.about_tagline));
        tag.setTextColor(getColor(R.color.text));
        tag.setPadding(dp(4), dp(2), dp(4), dp(24));
        col.addView(tag);
        col.addView(line(getString(R.string.setup_welcome_line)));
    }

    private void zone() {
        header(getString(R.string.dt_zone));
        final LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        // keeps the search field from taking focus (and the keyboard) when the page opens
        col.setFocusableInTouchMode(true);
        body.addView(col);

        final Switch auto = Rows.toggle(this, getString(R.string.dt_auto));
        auto.setChecked(Settings.Global.getInt(getContentResolver(), Settings.Global.AUTO_TIME, 1) == 1);
        auto.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton v, boolean on) {
                Settings.Global.putInt(getContentResolver(), Settings.Global.AUTO_TIME, on ? 1 : 0);
            }
        });
        ((LinearLayout.LayoutParams) auto.getLayoutParams()).topMargin = 0;
        col.addView(auto);
        final Switch h24 = Rows.toggle(this, getString(R.string.dt_24h));
        h24.setChecked(DateFormat.is24HourFormat(this));
        h24.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton v, boolean on) {
                DateTimeActivity.set24h(SetupActivity.this, on);
            }
        });
        col.addView(h24);

        final EditText find = new EditText(this);
        find.setHint(R.string.dt_zone_find);
        find.setSingleLine(true);
        find.setTextSize(15);
        col.addView(find);
        // 533 dp minus the keyboard leaves no room for the list under the two switches
        find.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override public void onFocusChange(View v, boolean has) {
                auto.setVisibility(has ? View.GONE : View.VISIBLE);
                h24.setVisibility(has ? View.GONE : View.VISIBLE);
            }
        });

        final List<TimeZone> all = DateTimeActivity.zones();
        final List<TimeZone> shown = new ArrayList<>(all);
        final ArrayAdapter<String> ad = new ArrayAdapter<>(this, android.R.layout.simple_list_item_single_choice);
        for (TimeZone tz : shown) ad.add(DateTimeActivity.zoneName(tz));
        final ListView lv = new ListView(this);
        lv.setChoiceMode(ListView.CHOICE_MODE_SINGLE);
        lv.setAdapter(ad);
        col.addView(lv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        markZone(lv, shown, true);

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
                        ad.add(DateTimeActivity.zoneName(tz));
                    }
                }
                markZone(lv, shown, q.isEmpty());
            }
        });
        lv.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override public void onItemClick(AdapterView<?> p, View v, int pos, long id) {
                String zid = shown.get(pos).getID();
                ((AlarmManager) getSystemService(ALARM_SERVICE)).setTimeZone(zid);
                // the process default follows on the TIMEZONE_CHANGED broadcast; don't wait for it
                TimeZone.setDefault(TimeZone.getTimeZone(zid));
                lv.setItemChecked(pos, true);
                hideKeyboard();
                col.requestFocus();
            }
        });
    }

    /**
     * Ticks the current zone. A unit that was never set is on GMT, which isn't a Region/City
     * entry: then nothing is ticked and the list opens at the zones with the same offset.
     */
    private static void markZone(ListView lv, List<TimeZone> shown, boolean scroll) {
        TimeZone cur = TimeZone.getDefault();
        lv.clearChoices();
        int at = -1;
        for (int i = 0; i < shown.size(); i++) {
            if (shown.get(i).getID().equals(cur.getID())) { at = i; break; }
        }
        if (at >= 0) {
            lv.setItemChecked(at, true);
        } else {
            long now = System.currentTimeMillis();
            for (int i = 0; i < shown.size(); i++) {
                if (shown.get(i).getOffset(now) == cur.getOffset(now)) { at = i; break; }
            }
        }
        if (scroll && at > 2) lv.setSelection(at - 2);
    }

    private void wifiPage() {
        header(getString(R.string.hub_wifi));
        LinearLayout col = scrollingColumn();
        col.addView(line(getString(R.string.setup_wifi_line)));
        wifi = new WifiList(this, col);
        if (resumed) wifi.resume();
    }

    private void namePage() {
        header(getString(R.string.bootname_title));
        LinearLayout col = scrollingColumn();
        col.addView(line(getString(R.string.setup_name_line)));
        name = new EditText(this);
        name.setSingleLine(true);
        name.setHint(R.string.bootname_hint);
        // same limits as the More page: 16 letters, capitals, like the stock wordmark
        name.setFilters(new InputFilter[] { new InputFilter.LengthFilter(16), new InputFilter.AllCaps() });
        name.setTextSize(22);
        name.setTypeface(Typeface.SERIF);
        name.setText(shownName());
        name.setSelection(name.length());
        col.addView(name);
    }

    /** Builds the new boot animation in the background; only when the name really changed. */
    private void applyName() {
        if (name == null) return;
        String n = name.getText().toString().trim();
        if (n.isEmpty()) n = BootName.DEFAULT;
        if (n.equals(shownName())) return;
        newName = n;
        saveName(getApplicationContext(), n);
    }

    // static so the background build doesn't hold on to this activity
    private static void saveName(final Context app, String n) {
        BootName.save(app, n, new BootName.Done() {
            @Override public void done(boolean ok) {
                Toast.makeText(app, ok ? R.string.bootname_done : R.string.bootname_failed, Toast.LENGTH_SHORT).show();
            }
        });
    }

    private void done() {
        header(getString(R.string.setup_done_title));
        LinearLayout col = scrollingColumn();
        col.addView(line(getString(R.string.setup_done_line)));
        col.addView(Rows.row(this, getString(R.string.dt_zone), DateTimeActivity.zoneName(TimeZone.getDefault()), null));
        android.net.wifi.WifiManager wm = (android.net.wifi.WifiManager) getSystemService(WIFI_SERVICE);
        String ssid = WifiActivity.current(wm);
        col.addView(Rows.row(this, getString(R.string.hub_wifi), ssid != null ? ssid : getString(R.string.setup_wifi_off), null));
        col.addView(Rows.row(this, getString(R.string.bootname_title), shownName(), null));
    }

    private String shownName() {
        return newName != null ? newName : BootName.current(this);
    }
}
