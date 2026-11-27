package org.bidhata.player;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.text.InputType;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/** The equalizer: graphic (10 sliders) or parametric (a list of filters), presets and files. */
public class SoundEqActivity extends Activity implements SoundEqView.Listener {

    private SoundEq eq;
    private SoundEqView graph;
    private TextView presetText, modeGraphic, modeParam;
    private Switch enabled;
    private LinearLayout bandsCard;
    private SoundUi.Slider preamp;
    private boolean binding;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.sound_eq);
        TextView title = (TextView) findViewById(R.id.title);
        title.setText(R.string.sound_eq);
        SoundUi.addBack(this, title);
        presetText = (TextView) findViewById(R.id.preset);
        modeGraphic = (TextView) findViewById(R.id.mode_graphic);
        modeParam = (TextView) findViewById(R.id.mode_param);
        enabled = (Switch) findViewById(R.id.enabled);
        graph = (SoundEqView) findViewById(R.id.graph);
        bandsCard = (LinearLayout) findViewById(R.id.bands);
        SoundUi.round(bandsCard);
        graph.setListener(this);

        enabled.setOnCheckedChangeListener((btn, on) -> {
            if (binding) return;
            eq.enabled = on;
            changed(true);
            bind();
        });
        modeGraphic.setOnClickListener(v -> setMode(false));
        modeParam.setOnClickListener(v -> setMode(true));

        LinearLayout preampCard = (LinearLayout) findViewById(R.id.preamp);
        SoundUi.round(preampCard);
        preamp = new SoundUi.Slider(preampCard, getString(R.string.sound_preamp),
                SoundUi.Scale.linear(-SoundEq.MAX_PREAMP, SoundEq.MAX_PREAMP, 0.1f), 0f, SoundUi::db, (v, done) -> {
                    eq.setPreamp(v);
                    changed(done);
                }).withButtons();
        preampCard.addView(preamp.view);

        findViewById(R.id.presets).setOnClickListener(v -> showPresets());
        findViewById(R.id.autoeq).setOnClickListener(v -> startActivity(new Intent(this, SoundAutoEqActivity.class)));
        findViewById(R.id.more).setOnClickListener(v -> showMore());
    }

    @Override
    protected void onResume() {
        super.onResume();
        // AutoEQ or an import may have replaced the EQ meanwhile
        eq = SoundEq.get(this);
        bind();
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        if (request == SoundFiles.PICK_TEXT && result == RESULT_OK) SoundFiles.onPicked(this, data, this::bind);
    }

    /** The engine hears every change; the settings file is written when a gesture ends. */
    private void changed(boolean save) {
        SoundSettings.pushEq(this, eq);
        if (save) eq.save(this);
    }

    private void edited() {
        eq.markEdited();
        presetText.setText(presetLabel(this, eq));
    }

    private void setMode(boolean parametric) {
        if (eq.parametric == parametric) return;
        eq.parametric = parametric;
        changed(true);
        bind();
    }

    // ---- showing the state ----

    static String presetLabel(Context c, SoundEq eq) {
        String n = eq.name();
        if (n.isEmpty()) {
            boolean flat = eq.parametric ? eq.bands.isEmpty() : isFlat(eq.gains);
            return c.getString(flat ? R.string.sound_flat : R.string.sound_custom);
        }
        return eq.edited() ? c.getString(R.string.sound_edited, n) : n;
    }

    private static boolean isFlat(float[] g) {
        for (float v : g) if (v != 0f) return false;
        return true;
    }

    private void bind() {
        binding = true;
        enabled.setChecked(eq.enabled);
        binding = false;
        presetText.setText(presetLabel(this, eq));
        styleMode(modeGraphic, !eq.parametric);
        styleMode(modeParam, eq.parametric);
        ViewGroup.LayoutParams lp = graph.getLayoutParams();
        lp.height = SoundUi.dp(this, eq.parametric ? 150 : 220);
        graph.setLayoutParams(lp);
        if (eq.parametric) graph.showBands(eq.bands); else graph.showGraphic(eq.gains);
        graph.setDim(!eq.enabled);
        preamp.set(eq.preamp());
        bindBands();
    }

    private void styleMode(TextView t, boolean on) {
        t.setBackgroundResource(on ? R.drawable.sound_seg_on : R.drawable.sound_seg_off);
        t.setTextColor(getColor(on ? R.color.bg : R.color.text_dim));
        t.setSelected(on);
    }

    private void bindBands() {
        bandsCard.removeAllViews();
        bandsCard.setVisibility(eq.parametric ? View.VISIBLE : View.GONE);
        if (!eq.parametric) return;
        String[] types = getResources().getStringArray(R.array.sound_band_types);
        if (eq.bands.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText(R.string.sound_no_bands);
            empty.setTextColor(getColor(R.color.text_dim));
            empty.setTextSize(13);
            int p = SoundUi.dp(this, 16);
            empty.setPadding(p, p, p, p);
            SoundUi.add(bandsCard, empty);
        }
        for (int i = 0; i < eq.bands.size(); i++) {
            final int index = i;
            final SoundBand band = eq.bands.get(i);
            View row = LayoutInflater.from(this).inflate(R.layout.sound_band_row, bandsCard, false);
            ((TextView) row.findViewById(R.id.badge)).setText(SoundBand.SHORT[band.type]);
            ((TextView) row.findViewById(R.id.title)).setText(band.hasGain()
                    ? getString(R.string.sound_band_title, SoundUi.hz(band.freq), SoundUi.db(band.gain)) : SoundUi.hz(band.freq));
            ((TextView) row.findViewById(R.id.sub)).setText(getString(R.string.sound_band_sub, types[band.type],
                    SoundUi.num(band.q, "%.2f")));
            Switch on = (Switch) row.findViewById(R.id.toggle);
            on.setChecked(band.on);
            on.setContentDescription(getString(R.string.sound_band_n, i + 1));
            on.setOnCheckedChangeListener((btn, checked) -> {
                band.on = checked;
                edited();
                graph.showBands(eq.bands);
                changed(true);
            });
            row.setAlpha(band.on ? 1f : 0.55f);
            row.setOnClickListener(v -> editBand(index));
            row.setOnLongClickListener(v -> {
                confirmDelete(index);
                return true;
            });
            SoundUi.add(bandsCard, row);
        }
        View add = LayoutInflater.from(this).inflate(R.layout.sound_row, bandsCard, false);
        TextView title = (TextView) add.findViewById(R.id.title);
        title.setText(R.string.sound_add_band);
        title.setTextColor(getColor(R.color.accent));
        title.setCompoundDrawablesWithIntrinsicBounds(R.drawable.sound_ic_add, 0, 0, 0);
        title.setCompoundDrawablePadding(SoundUi.dp(this, 12));
        if (eq.bands.size() >= SoundEq.MAX_BANDS) {
            TextView sub = (TextView) add.findViewById(R.id.sub);
            sub.setText(R.string.sound_add_band_full);
            sub.setVisibility(View.VISIBLE);
            SoundUi.setEnabled(add, false);
        }
        add.setOnClickListener(v -> addBand());
        SoundUi.add(bandsCard, add);
    }

    // ---- graphic sliders ----

    @Override
    public void onBandChanged(int band, float db) {
        eq.gains[band] = db;
        edited();
        changed(false);
    }

    @Override
    public void onBandsCommitted() { changed(true); }

    // ---- parametric bands ----

    private void addBand() {
        if (eq.bands.size() >= SoundEq.MAX_BANDS) return;
        eq.bands.add(new SoundBand(SoundBand.PEAKING, 1000f, 0f, 1f));
        edited();
        changed(true);
        bind();
        editBand(eq.bands.size() - 1);
    }

    private void confirmDelete(final int index) {
        SoundUi.show(new AlertDialog.Builder(this, R.style.Theme_Player_Dialog)
                .setMessage(R.string.sound_delete_band_q)
                .setPositiveButton(R.string.sound_delete, (d, w) -> deleteBand(index))
                .setNegativeButton(R.string.sound_cancel, null));
    }

    private void deleteBand(int index) {
        if (index < 0 || index >= eq.bands.size()) return;
        eq.bands.remove(index);
        edited();
        changed(true);
        bind();
    }

    /** Type, frequency, gain and Q, heard live; Cancel puts the band back as it was. */
    private void editBand(final int index) {
        final SoundBand band = eq.bands.get(index);
        final SoundBand before = band.copy();
        final String[] types = getResources().getStringArray(R.array.sound_band_types);

        ScrollView sv = new ScrollView(this);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(0, SoundUi.dp(this, 8), 0, 0);
        sv.addView(col);

        final Runnable live = () -> {
            graph.showBands(eq.bands);
            changed(false);
        };
        final SoundUi.Slider[] gain = new SoundUi.Slider[1];

        View typeRow = LayoutInflater.from(this).inflate(R.layout.sound_row, col, false);
        ((TextView) typeRow.findViewById(R.id.title)).setText(R.string.sound_type);
        final TextView typeValue = (TextView) typeRow.findViewById(R.id.value);
        typeValue.setVisibility(View.VISIBLE);
        typeValue.setText(types[band.type]);
        typeRow.setOnClickListener(v -> SoundUi.show(new AlertDialog.Builder(this, R.style.Theme_Player_Dialog)
                .setTitle(R.string.sound_type)
                .setSingleChoiceItems(types, band.type, (d, which) -> {
                    band.type = which;
                    typeValue.setText(types[which]);
                    gain[0].setEnabled(band.hasGain());
                    live.run();
                    d.dismiss();
                })
                .setNegativeButton(R.string.sound_cancel, null)));
        col.addView(typeRow);

        SoundUi.Slider freq = new SoundUi.Slider(col, getString(R.string.sound_freq),
                SoundUi.Scale.log(SoundBand.MIN_FREQ, SoundBand.MAX_FREQ, 1000), band.freq, SoundUi::hz, (v, done) -> {
                    band.freq = Math.round(v);
                    live.run();
                }).withButtons();
        col.addView(freq.view);
        gain[0] = new SoundUi.Slider(col, getString(R.string.sound_gain),
                SoundUi.Scale.linear(-SoundBand.MAX_GAIN, SoundBand.MAX_GAIN, 0.1f), band.gain, SoundUi::db, (v, done) -> {
                    band.gain = v;
                    live.run();
                }).withButtons();
        gain[0].setEnabled(band.hasGain());
        col.addView(gain[0].view);
        SoundUi.Slider q = new SoundUi.Slider(col, getString(R.string.sound_q),
                SoundUi.Scale.log(SoundBand.MIN_Q, SoundBand.MAX_Q, 1000), band.q, v -> SoundUi.num(v, "%.2f"), (v, done) -> {
                    band.q = Math.round(v * 100f) / 100f;
                    live.run();
                }).withButtons();
        col.addView(q.view);

        SoundUi.show(new AlertDialog.Builder(this, R.style.Theme_Player_Dialog)
                .setTitle(getString(R.string.sound_band_n, index + 1))
                .setView(sv)
                .setPositiveButton(R.string.sound_done, (d, w) -> {
                    band.clamp();
                    edited();
                    changed(true);
                    bind();
                })
                .setNegativeButton(R.string.sound_cancel, (d, w) -> restore(index, before))
                .setNeutralButton(R.string.sound_delete, (d, w) -> deleteBand(index))
                .setOnCancelListener(d -> restore(index, before)));
    }

    private void restore(int index, SoundBand before) {
        if (index < eq.bands.size()) eq.bands.set(index, before);
        changed(true);
        bind();
    }

    // ---- presets ----

    private void showPresets() {
        final List<SoundEq.Preset> builtIn = SoundEq.builtIns(this);
        final List<SoundEq.Preset> mine = SoundEq.userPresets(this);
        final List<Object> items = new ArrayList<>();
        items.add(getString(R.string.sound_builtin));
        items.addAll(builtIn);
        if (!mine.isEmpty()) {
            items.add(getString(R.string.sound_yours));
            items.addAll(mine);
        }
        final String current = eq.edited() ? "" : eq.name();
        BaseAdapter adapter = new BaseAdapter() {
            @Override public int getCount() { return items.size(); }
            @Override public Object getItem(int i) { return items.get(i); }
            @Override public long getItemId(int i) { return i; }
            @Override public int getViewTypeCount() { return 2; }
            @Override public int getItemViewType(int i) { return items.get(i) instanceof String ? 0 : 1; }
            @Override public boolean areAllItemsEnabled() { return false; }
            @Override public boolean isEnabled(int i) { return !(items.get(i) instanceof String); }

            @Override
            public View getView(int i, View convert, ViewGroup parent) {
                Object o = items.get(i);
                if (o instanceof String) {
                    TextView h = convert != null ? (TextView) convert
                            : (TextView) LayoutInflater.from(SoundEqActivity.this).inflate(R.layout.sound_header, parent, false);
                    h.setPadding(SoundUi.dp(SoundEqActivity.this, 24), SoundUi.dp(SoundEqActivity.this, 10), 0,
                            SoundUi.dp(SoundEqActivity.this, 4));
                    h.setText((String) o);
                    return h;
                }
                View v = convert != null ? convert
                        : LayoutInflater.from(SoundEqActivity.this).inflate(R.layout.sound_row, parent, false);
                v.setPadding(SoundUi.dp(SoundEqActivity.this, 24), 0, SoundUi.dp(SoundEqActivity.this, 24), 0);
                SoundEq.Preset p = (SoundEq.Preset) o;
                TextView title = (TextView) v.findViewById(R.id.title);
                TextView sub = (TextView) v.findViewById(R.id.sub);
                title.setText(p.name);
                title.setTextColor(getColor(p.name.equals(current) ? R.color.accent : R.color.text));
                sub.setVisibility(View.VISIBLE);
                sub.setText(p.parametric ? getString(R.string.sound_parametric_n, p.bands.size())
                        : getString(R.string.sound_graphic_n));
                return v;
            }
        };
        final AlertDialog d = new AlertDialog.Builder(this, R.style.Theme_Player_Dialog)
                .setTitle(R.string.sound_presets)
                .setAdapter(adapter, (dlg, which) -> load((SoundEq.Preset) items.get(which)))
                .setNegativeButton(R.string.sound_cancel, null)
                .create();
        d.getListView().setOnItemLongClickListener((parent, view, pos, id) -> {
            Object o = items.get(pos);
            if (!(o instanceof SoundEq.Preset)) return false;
            SoundEq.Preset p = (SoundEq.Preset) o;
            if (!mine.contains(p)) return false;
            d.dismiss();
            manage(p);
            return true;
        });
        d.setCanceledOnTouchOutside(true);
        d.show();
    }

    private void load(SoundEq.Preset p) {
        eq.apply(p);
        changed(true);
        bind();
    }

    /** Long press on one of your presets: rename, export or delete it. */
    private void manage(final SoundEq.Preset p) {
        String[] actions = { getString(R.string.sound_rename), getString(R.string.sound_export), getString(R.string.sound_delete) };
        SoundUi.show(new AlertDialog.Builder(this, R.style.Theme_Player_Dialog)
                .setTitle(p.name)
                .setItems(actions, (d, which) -> {
                    if (which == 0) askName(p.name, name -> {
                        List<SoundEq.Preset> list = SoundEq.userPresets(this);
                        for (SoundEq.Preset x : list) if (x.name.equals(p.name)) x.name = name;
                        SoundEq.saveUserPresets(this, list);
                        if (p.name.equals(eq.name())) {
                            if (eq.parametric) eq.paramName = name; else eq.graphicName = name;
                            eq.save(this);
                            bind();
                        }
                    });
                    else if (which == 1) SoundFiles.export(this, p);
                    else SoundUi.show(new AlertDialog.Builder(this, R.style.Theme_Player_Dialog)
                            .setMessage(getString(R.string.sound_delete_preset_q, p.name))
                            .setPositiveButton(R.string.sound_delete, (d2, w2) -> {
                                List<SoundEq.Preset> list = SoundEq.userPresets(this);
                                for (int i = list.size() - 1; i >= 0; i--) if (list.get(i).name.equals(p.name)) list.remove(i);
                                SoundEq.saveUserPresets(this, list);
                            })
                            .setNegativeButton(R.string.sound_cancel, null));
                })
                .setNegativeButton(R.string.sound_cancel, null));
    }

    interface OnName { void named(String name); }

    private void askName(String initial, final OnName after) {
        final EditText edit = new EditText(this);
        edit.setSingleLine(true);
        edit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        edit.setHint(R.string.sound_preset_name);
        edit.setText(initial);
        edit.setSelectAllOnFocus(true);
        FrameLayout box = new FrameLayout(this);
        int p = SoundUi.dp(this, 20);
        box.setPadding(p, SoundUi.dp(this, 8), p, 0);
        box.addView(edit);
        SoundUi.show(new AlertDialog.Builder(this, R.style.Theme_Player_Dialog)
                .setTitle(R.string.sound_preset_name)
                .setView(box)
                .setPositiveButton(R.string.sound_ok, (d, w) -> {
                    String name = edit.getText().toString().trim();
                    if (!name.isEmpty()) after.named(name);
                })
                .setNegativeButton(R.string.sound_cancel, null));
    }

    // ---- more ----

    private void showMore() {
        String[] actions = {
            getString(R.string.sound_save_preset),
            getString(R.string.sound_auto_preamp),
            getString(R.string.sound_import_text),
            getString(R.string.sound_import_folder),
            getString(R.string.sound_export),
            getString(R.string.sound_clear),
        };
        SoundUi.show(new AlertDialog.Builder(this, R.style.Theme_Player_Dialog)
                .setItems(actions, (d, which) -> {
                    switch (which) {
                        case 0: savePreset(); break;
                        case 1: autoPreamp(); break;
                        case 2: SoundFiles.pickText(this, this::bind); break;
                        case 3: SoundFiles.importFromFolder(this, this::bind); break;
                        case 4: SoundFiles.export(this, eq.toPreset(presetLabel(this, eq))); break;
                        default: clear(); break;
                    }
                })
                .setNegativeButton(R.string.sound_cancel, null));
    }

    private void savePreset() {
        String start = eq.name().isEmpty() ? "" : eq.name();
        askName(start, name -> {
            SoundEq.putUserPreset(this, eq.toPreset(name));
            if (eq.parametric) { eq.paramName = name; eq.paramEdited = false; }
            else { eq.graphicName = name; eq.graphicEdited = false; }
            eq.save(this);
            bind();
            Toast.makeText(this, getString(R.string.sound_saved, name), Toast.LENGTH_SHORT).show();
        });
    }

    /** Just enough cut that the loudest point of the curve reaches 0 dB, never a boost. */
    private void autoPreamp() {
        float peak = SoundEq.peakDb(eq.activeBands());
        eq.setPreamp(-Math.round(peak * 10f) / 10f);
        changed(true);
        bind();
        Toast.makeText(this, getString(R.string.sound_preamp_set, SoundUi.db(eq.preamp())), Toast.LENGTH_SHORT).show();
    }

    private void clear() {
        if (eq.parametric) {
            eq.bands.clear();
            eq.paramName = "";
            eq.paramEdited = false;
            eq.autoEqId = "";
            eq.paramPreamp = 0f;
        } else {
            for (int i = 0; i < 10; i++) eq.gains[i] = 0f;
            eq.graphicName = "";
            eq.graphicEdited = false;
            eq.graphicPreamp = 0f;
        }
        changed(true);
        bind();
    }

    @Override
    protected void onPause() {
        super.onPause();
        eq.save(this);
    }
}
