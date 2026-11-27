package org.bidhata.player;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Headphone correction from AutoEq's measurements, bundled offline (assets/autoeq). Picking a
 * model loads its parametric filters and preamp into the equalizer.
 */
public class SoundAutoEqActivity extends Activity {

    /** One headphone of the catalogue. */
    static final class Model {
        final String id, brand, model, type, source, key;
        final float preamp;
        final float[][] filters; // {freq, gain, q, type}

        Model(String id, String brand, String model, String type, String source, float preamp, float[][] filters) {
            this.id = id; this.brand = brand; this.model = model; this.type = type; this.source = source;
            this.preamp = preamp; this.filters = filters;
            key = (brand + " " + model + " " + type).toLowerCase(Locale.ROOT);
        }

        String name() { return model.toLowerCase(Locale.ROOT).startsWith(brand.toLowerCase(Locale.ROOT)) ? model : brand + " " + model; }

        SoundEq.Preset preset() {
            ArrayList<SoundBand> bands = new ArrayList<>();
            for (float[] f : filters) bands.add(new SoundBand((int) f[3], f[0], f[1], f[2]));
            return new SoundEq.Preset(name(), preamp, bands);
        }
    }

    // parsed once per process; ~470 small entries
    private static volatile List<Model> catalogue;

    private final List<Model> shown = new ArrayList<>();
    private Adapter adapter;
    private EditText search;
    private TextView intro, empty;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.sound_autoeq);
        TextView title = (TextView) findViewById(R.id.title);
        title.setText(R.string.sound_autoeq);
        SoundUi.addBack(this, title);
        intro = (TextView) findViewById(R.id.intro);
        search = (EditText) findViewById(R.id.search);
        ListView list = (ListView) findViewById(R.id.list);

        list.addHeaderView(actionRow(list, R.string.sound_import_text, v -> SoundFiles.pickText(this, this::finish)), null, false);
        list.addHeaderView(actionRow(list, R.string.sound_import_folder,
                v -> SoundFiles.importFromFolder(this, this::finish)), null, false);

        empty = new TextView(this);
        empty.setTextColor(getColor(R.color.text_dim));
        empty.setTextSize(13);
        int p = SoundUi.dp(this, 16);
        empty.setPadding(p, p, p, 0);
        empty.setText(R.string.sound_autoeq_none);
        empty.setVisibility(View.GONE);
        TextView credit = new TextView(this);
        credit.setTextColor(getColor(R.color.text_dim));
        credit.setTextSize(11);
        credit.setPadding(p, p, p, p * 2);
        credit.setText(R.string.sound_autoeq_credit);
        android.widget.LinearLayout footer = new android.widget.LinearLayout(this);
        footer.setOrientation(android.widget.LinearLayout.VERTICAL);
        footer.addView(empty);
        footer.addView(credit);
        list.addFooterView(footer, null, false);

        adapter = new Adapter();
        list.setAdapter(adapter);
        list.setOnItemClickListener((parent, view, pos, id) -> {
            Object o = parent.getItemAtPosition(pos);
            if (o instanceof Model) pick((Model) o);
        });

        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int c, int d) { }
            @Override public void onTextChanged(CharSequence s, int a, int c, int d) { }
            @Override public void afterTextChanged(Editable s) { filter(); }
        });
        search.setOnEditorActionListener((v, action, e) -> {
            if (action == EditorInfo.IME_ACTION_SEARCH) {
                hideKeyboard();
                return true;
            }
            return false;
        });

        if (catalogue != null) {
            ready();
        } else {
            final Context app = getApplicationContext();
            new Thread(() -> {
                List<Model> m = load(app);
                catalogue = m;
                runOnUiThread(() -> { if (!isDestroyed()) ready(); });
            }, "autoeq").start();
        }
    }

    private View actionRow(ListView list, int title, View.OnClickListener click) {
        View row = LayoutInflater.from(this).inflate(R.layout.row_item, list, false);
        TextView t = (TextView) row.findViewById(R.id.title);
        t.setText(title);
        t.setTextColor(getColor(R.color.accent));
        row.findViewById(R.id.sub).setVisibility(View.GONE);
        ImageView icon = (ImageView) row.findViewById(R.id.cover);
        icon.setScaleType(ImageView.ScaleType.CENTER);
        icon.setImageResource(R.drawable.sound_ic_file);
        row.setOnClickListener(click);
        return row;
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        if (request == SoundFiles.PICK_TEXT && result == RESULT_OK) SoundFiles.onPicked(this, data, this::finish);
    }

    private void ready() {
        intro.setText(getString(R.string.sound_autoeq_intro, catalogue.size()));
        filter();
    }

    private void filter() {
        shown.clear();
        if (catalogue != null) {
            String[] words = search.getText().toString().toLowerCase(Locale.ROOT).trim().split("\\s+");
            for (Model m : catalogue) {
                boolean ok = true;
                for (String w : words) if (!w.isEmpty() && !m.key.contains(w)) { ok = false; break; }
                if (ok) shown.add(m);
            }
            empty.setVisibility(shown.isEmpty() ? View.VISIBLE : View.GONE);
        }
        adapter.notifyDataSetChanged();
    }

    private void pick(Model m) {
        hideKeyboard();
        SoundEq eq = SoundEq.get(this);
        eq.apply(m.preset());
        eq.autoEqId = m.id;
        eq.save(this);
        SoundSettings.pushEq(this, eq);
        Toast.makeText(this, getString(R.string.sound_autoeq_loaded, m.name()), Toast.LENGTH_SHORT).show();
        finish();
    }

    private void hideKeyboard() {
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(search.getWindowToken(), 0);
    }

    // ---- catalogue ----

    /** Background thread. Entries with anything the engine can't run are left out, never altered. */
    static List<Model> load(Context c) {
        ArrayList<Model> out = new ArrayList<>();
        try (InputStream in = c.getAssets().open("autoeq/autoeq_catalog.json")) {
            ByteArrayOutputStream buf = new ByteArrayOutputStream(160 * 1024);
            byte[] b = new byte[16384];
            int n;
            while ((n = in.read(b)) > 0) buf.write(b, 0, n);
            JSONArray a = new JSONArray(new String(buf.toByteArray(), StandardCharsets.UTF_8));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o == null) continue;
                JSONArray g = o.optJSONArray("g");
                if (g == null || g.length() == 0 || g.length() > SoundEq.MAX_BANDS) continue;
                float[][] f = new float[g.length()][];
                boolean ok = true;
                for (int k = 0; k < g.length() && ok; k++) {
                    JSONArray x = g.optJSONArray(k);
                    int type = x != null && x.length() >= 4 ? SoundEqText.type(x.optString(3)) : -1;
                    if (type < 0) { ok = false; break; }
                    f[k] = new float[] { (float) x.optDouble(0), (float) x.optDouble(1), (float) x.optDouble(2), type };
                }
                if (!ok) continue;
                out.add(new Model(o.optString("id"), o.optString("b"), o.optString("m"), o.optString("t"),
                        o.optString("s"), (float) o.optDouble("pa", 0), f));
            }
        } catch (Exception e) {
            android.util.Log.w(PlaybackService.TAG, "autoeq catalogue " + e);
        }
        Collections.sort(out, (x, y) -> x.key.compareTo(y.key));
        return out;
    }

    private final class Adapter extends BaseAdapter {
        @Override public int getCount() { return shown.size(); }
        @Override public Model getItem(int i) { return shown.get(i); }
        @Override public long getItemId(int i) { return i; }

        @Override
        public View getView(int i, View convert, ViewGroup parent) {
            View v = Rows.recycle(SoundAutoEqActivity.this, convert, parent, R.layout.row_item);
            Rows.Holder h = (Rows.Holder) v.getTag();
            Model m = shown.get(i);
            h.title.setText(m.name());
            boolean current = m.id.equals(SoundEq.get(SoundAutoEqActivity.this).autoEqId);
            h.title.setTextColor(getColor(current ? R.color.accent : R.color.text));
            h.sub.setText(m.source.isEmpty() ? m.type : m.type + " · " + m.source);
            h.cover.setScaleType(ImageView.ScaleType.CENTER);
            h.cover.setImageResource(R.drawable.sound_ic_headphones);
            return v;
        }
    }
}
