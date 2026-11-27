package org.bidhata.launcher;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.ColorStateList;
import android.os.Bundle;
import android.os.StatFs;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.text.format.Formatter;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;

/** Settings -> Storage -> SD card tools: look after the card without a PC. */
public class SdCardActivity extends Activity implements SdJobs.Listener {

    private SdJobs jobs;
    private SdCard card;

    private LinearLayout cardRow, spaceRow, idRow, workRow, ejectRow;
    private TextView workHeading;
    private ProgressBar spaceBar, workBar;
    private TextView stop;
    private View tools;
    private AlertDialog dialog;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        jobs = SdJobs.get(this);
        LinearLayout col = Rows.page(this);
        col.addView(Rows.title(this, getString(R.string.sd_title)));

        col.addView(Rows.heading(this, getString(R.string.sd_heading_card)));
        cardRow = Rows.row(this, getString(R.string.sd_no_label), null, null);
        col.addView(cardRow);
        spaceRow = Rows.row(this, "", null, null);
        spaceBar = bar();
        spaceRow.addView(spaceBar);
        col.addView(spaceRow);
        idRow = Rows.row(this, "", null, null);
        col.addView(idRow);

        // progress of the running task, with Stop for the ones that may be stopped
        workHeading = Rows.heading(this, getString(R.string.sd_heading_working));
        col.addView(workHeading);
        workRow = Rows.row(this, "", null, null);
        workBar = bar();
        workRow.addView(workBar);
        stop = new TextView(this);
        stop.setText(R.string.sd_stop);
        stop.setTextColor(getColor(R.color.accent));
        stop.setTextSize(15);
        stop.setPadding(0, Rows.dp(this, 10), 0, Rows.dp(this, 2));
        stop.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { jobs.cancel(); }
        });
        workRow.addView(stop);
        col.addView(workRow);

        LinearLayout t = new LinearLayout(this);
        t.setOrientation(LinearLayout.VERTICAL);
        tools = t;
        t.addView(Rows.heading(this, getString(R.string.sd_heading_tools)));
        ejectRow = Rows.row(this, getString(R.string.sd_eject), getString(R.string.sd_eject_sub), new View.OnClickListener() {
            @Override public void onClick(View v) { ejectOrMount(); }
        });
        t.addView(ejectRow);
        t.addView(Rows.row(this, getString(R.string.sd_check), getString(R.string.sd_check_sub), new View.OnClickListener() {
            @Override public void onClick(View v) { askCheck(); }
        }));
        t.addView(Rows.row(this, getString(R.string.sd_speed), getString(R.string.sd_speed_sub), new View.OnClickListener() {
            @Override public void onClick(View v) { askSpeed(); }
        }));
        t.addView(Rows.row(this, getString(R.string.sd_junk), getString(R.string.sd_junk_sub), new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (ready(true)) started(jobs.scan(card.id));
            }
        }));
        t.addView(Rows.row(this, getString(R.string.sd_format), getString(R.string.sd_format_sub), new View.OnClickListener() {
            @Override public void onClick(View v) { askFormat(); }
        }));
        t.addView(Rows.row(this, getString(R.string.sd_trim), getString(R.string.sd_trim_sub), new View.OnClickListener() {
            @Override public void onClick(View v) {
                show(new AlertDialog.Builder(SdCardActivity.this, R.style.Theme_Bidhata_Dialog)
                        .setTitle(R.string.sd_trim).setMessage(getString(R.string.sd_trim_text))
                        .setPositiveButton(R.string.sd_close, null));
            }
        }));
        col.addView(t);
    }

    private ProgressBar bar() {
        ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(1000);
        bar.setProgressTintList(ColorStateList.valueOf(getColor(R.color.accent)));
        bar.setIndeterminateTintList(ColorStateList.valueOf(getColor(R.color.accent)));
        bar.setPadding(0, Rows.dp(this, 8), 0, 0);
        return bar;
    }

    @Override
    protected void onStart() {
        super.onStart();
        IntentFilter f = new IntentFilter();
        f.addAction(Intent.ACTION_MEDIA_MOUNTED);
        f.addAction(Intent.ACTION_MEDIA_UNMOUNTED);
        f.addAction(Intent.ACTION_MEDIA_CHECKING);
        f.addAction(Intent.ACTION_MEDIA_EJECT);
        f.addAction(Intent.ACTION_MEDIA_REMOVED);
        f.addAction(Intent.ACTION_MEDIA_BAD_REMOVAL);
        f.addAction(Intent.ACTION_MEDIA_UNMOUNTABLE);
        f.addAction(Intent.ACTION_MEDIA_NOFS);
        f.addDataScheme("file");
        registerReceiver(media, f);
        workHeading.setVisibility(View.GONE);
        workRow.setVisibility(View.GONE);
        refresh();
        jobs.setListener(this);
        if (jobs.running() == null && card != null && card.mounted()) jobs.cleanLeftovers(card);
    }

    @Override
    protected void onStop() {
        super.onStop();
        unregisterReceiver(media);
        jobs.setListener(null);
        jobs.stopPageJobs();
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        // a junk list or format question is only good for the card as it was just now
        if (dialog != null) dialog.dismiss();
        dialog = null;
    }

    private final BroadcastReceiver media = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            // someone else is ejecting the card: let go of any file we have open on it
            if (Intent.ACTION_MEDIA_EJECT.equals(i.getAction())) jobs.stopPageJobs();
            refresh();
        }
    };

    // ---------------------------------------------------------------- the card

    private void refresh() {
        String err = null;
        try {
            card = SdCard.find(this);
        } catch (Exception e) {
            card = null;
            err = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
        }
        boolean has = card != null && card.state != SdCard.REMOVED && card.state != SdCard.BAD_REMOVAL;
        spaceRow.setVisibility(has && card.mounted() ? View.VISIBLE : View.GONE);
        idRow.setVisibility(has ? View.VISIBLE : View.GONE);
        tools.setVisibility(has ? View.VISIBLE : View.GONE);
        if (!has) {
            setLabel(cardRow, getString(R.string.sd_title));
            Rows.setSub(cardRow, err != null ? getString(R.string.sd_error, err) : getString(R.string.sd_none));
            return;
        }
        setLabel(cardRow, card.fsLabel.isEmpty() ? getString(R.string.sd_no_label) : card.fsLabel);
        String fs = fsName(card.fsType);
        Rows.setSub(cardRow, (fs.isEmpty() ? "" : fs + " · ") + stateName(card.state));

        if (card.mounted()) {
            try {
                StatFs s = new StatFs(card.internalPath);
                long total = s.getTotalBytes(), free = s.getAvailableBytes(), used = total - free;
                setLabel(spaceRow, getString(R.string.storage_used, Formatter.formatShortFileSize(this, used),
                        Formatter.formatShortFileSize(this, total), Formatter.formatShortFileSize(this, free)));
                spaceBar.setProgress(total > 0 ? (int) (used * 1000 / total) : 0);
            } catch (RuntimeException e) {
                spaceRow.setVisibility(View.GONE);
            }
        }

        String manfid = card.sys("device/manfid");
        String name = card.sys("device/name");
        String maker = SdCard.maker(manfid);
        if (maker == null) maker = manfid.isEmpty() ? "" : getString(R.string.sd_unknown_maker, manfid);
        setLabel(idRow, (maker + " " + name).trim() + " · " + Formatter.formatShortFileSize(this, card.diskSize));
        StringBuilder sub = new StringBuilder(card.kind());
        add(sub, R.string.sd_made, card.sys("device/date"));
        add(sub, R.string.sd_oem, SdCard.oem(card.sys("device/oemid")));
        add(sub, R.string.sd_serial, card.sys("device/serial"));
        long discard = card.discardMax();
        if (discard >= 0) sub.append('\n').append(getString(discard > 0 ? R.string.sd_discard_yes : R.string.sd_discard_no));
        String cid = card.sys("device/cid");
        if (!cid.isEmpty()) sub.append('\n').append(getString(R.string.sd_cid, cid));
        Rows.setSub(idRow, sub.toString());

        boolean mounted = card.mounted();
        setLabel(ejectRow, getString(mounted ? R.string.sd_eject : R.string.sd_mount));
        Rows.setSub(ejectRow, getString(mounted ? R.string.sd_eject_sub : R.string.sd_mount_sub));
    }

    private void add(StringBuilder sb, int fmt, String v) {
        if (v == null || v.isEmpty()) return;
        if (sb.length() > 0) sb.append(" · ");
        sb.append(getString(fmt, v));
    }

    private static void setLabel(LinearLayout row, CharSequence text) {
        ((TextView) row.getChildAt(0)).setText(text);
    }

    private String fsName(String t) {
        switch (t) {
            case "vfat": return card.diskSize > 2L * 1024 * 1024 * 1024 ? "FAT32" : "FAT";
            case "exfat": return "exFAT";
            case "ntfs": return "NTFS";
            default: return t.toUpperCase(java.util.Locale.US);
        }
    }

    private String stateName(int s) {
        switch (s) {
            case SdCard.UNMOUNTED: return getString(R.string.sd_state_unmounted);
            case SdCard.CHECKING: return getString(R.string.sd_state_checking);
            case SdCard.MOUNTED: return getString(R.string.sd_state_mounted);
            case SdCard.MOUNTED_RO: return getString(R.string.sd_state_mounted_ro);
            case SdCard.FORMATTING: return getString(R.string.sd_state_formatting);
            case SdCard.EJECTING: return getString(R.string.sd_state_ejecting);
            case SdCard.UNMOUNTABLE: return getString(R.string.sd_state_unmountable);
            default: return getString(R.string.sd_state_removed);
        }
    }

    /** May a task start now? Toasts why not. */
    private boolean ready(boolean needMounted) {
        if (jobs.running() != null || card == null || card.busy()) {
            Toast.makeText(this, card == null ? R.string.sd_none : R.string.sd_busy, Toast.LENGTH_SHORT).show();
            return false;
        }
        if (needMounted && !card.mounted()) {
            Toast.makeText(this, R.string.sd_need_mounted, Toast.LENGTH_SHORT).show();
            return false;
        }
        return true;
    }

    private void started(boolean ok) {
        if (!ok) Toast.makeText(this, R.string.sd_busy, Toast.LENGTH_SHORT).show();
    }

    // ---------------------------------------------------------------- jobs report back

    @Override
    public void onProgress(SdJobs.Kind k, String text, int pct) {
        // page jobs stop when the page goes away, so the screen must not time out under them
        if (!k.volume) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        workHeading.setVisibility(View.VISIBLE);
        workRow.setVisibility(View.VISIBLE);
        setLabel(workRow, text);
        workBar.setIndeterminate(pct < 0);
        if (pct >= 0) workBar.setProgress(pct * 10);
        stop.setVisibility(k.volume || k == SdJobs.Kind.COUNT ? View.GONE : View.VISIBLE);
        if (k.volume) refresh();
    }

    @Override
    public void onDone(SdJobs.Kind k, SdJobs.Result r) {
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        workHeading.setVisibility(View.GONE);
        workRow.setVisibility(View.GONE);
        refresh();
        if (k == SdJobs.Kind.SCAN && r.junk != null) {
            showJunk(r.junk);
        } else if (k == SdJobs.Kind.COUNT) {
            if (card != null) formatStep1(r.ok ? r.files : -1, r.more);
        } else {
            show(new AlertDialog.Builder(this, R.style.Theme_Bidhata_Dialog)
                    .setTitle(r.title).setMessage(r.text)
                    .setPositiveButton(R.string.sd_close, null));
        }
    }

    /** Every dialog here: Close/Cancel button, tap outside dismisses, gone when the page is left. */
    private AlertDialog show(AlertDialog.Builder b) {
        if (dialog != null) dialog.dismiss();
        dialog = b.create();
        dialog.setCanceledOnTouchOutside(true);
        dialog.show();
        return dialog;
    }

    // ---------------------------------------------------------------- eject / mount / check

    private void ejectOrMount() {
        if (!ready(false)) return;
        if (!card.mounted()) {
            started(jobs.mount(card.id));
            return;
        }
        final String id = card.id;
        show(new AlertDialog.Builder(this, R.style.Theme_Bidhata_Dialog)
                .setTitle(R.string.sd_eject).setMessage(R.string.sd_eject_q)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.sd_eject, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) { started(jobs.eject(id)); }
                }));
    }

    private void askCheck() {
        if (!ready(false)) return;
        final String id = card.id;
        show(new AlertDialog.Builder(this, R.style.Theme_Bidhata_Dialog)
                .setTitle(R.string.sd_check).setMessage(R.string.sd_check_q)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.sd_check_go, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) { started(jobs.check(id)); }
                }));
    }

    // ---------------------------------------------------------------- speed test

    private void askSpeed() {
        if (!ready(true)) return;
        final String id = card.id;
        final int[] sizes = {16, 64, 256};
        String[] names = {"16 MB", "64 MB", "256 MB"};
        show(new AlertDialog.Builder(this, R.style.Theme_Bidhata_Dialog)
                .setTitle(R.string.sd_speed_size)
                .setItems(names, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) { started(jobs.speed(id, sizes[w])); }
                })
                .setNegativeButton(android.R.string.cancel, null));
    }

    // ---------------------------------------------------------------- junk

    private static final int[] CAT_NAMES = {R.string.sd_cat_thumbs, R.string.sd_cat_dsstore,
            R.string.sd_cat_appledouble, R.string.sd_cat_desktopini, R.string.sd_cat_thumbdir,
            R.string.sd_cat_lost, R.string.sd_cat_empty};

    private void showJunk(final SdJobs.Junk j) {
        if (j.items.isEmpty()) {
            show(new AlertDialog.Builder(this, R.style.Theme_Bidhata_Dialog)
                    .setTitle(R.string.sd_junk).setMessage(R.string.sd_junk_nothing)
                    .setPositiveButton(R.string.sd_close, null));
            return;
        }
        final String total = Formatter.formatShortFileSize(this, j.total);
        StringBuilder sb = new StringBuilder(getString(R.string.sd_junk_found, j.items.size(), total)).append('\n');
        for (int c = 0; c < SdJobs.CATS; c++) {
            if (j.count[c] == 0) continue;
            sb.append('\n').append(getString(CAT_NAMES[c])).append(": ").append(j.count[c]);
            if (c != SdJobs.EMPTY_DIR) sb.append(" · ").append(Formatter.formatShortFileSize(this, j.bytes[c]));
        }
        sb.append("\n\n");
        int shown = 0;
        for (SdJobs.Item it : j.items) {
            if (shown++ == 300) {
                sb.append(getString(R.string.sd_junk_more, j.items.size() - 300));
                break;
            }
            String p = it.f.getPath().substring(j.internal.length());
            sb.append(p).append(it.cat == SdJobs.THUMB_DIR || it.cat == SdJobs.EMPTY_DIR ? "/" : "").append('\n');
        }

        TextView list = new TextView(this);
        list.setText(sb.toString().trim());
        list.setTextColor(getColor(R.color.text));
        list.setTextSize(12);
        list.setTextIsSelectable(false);
        int pad = Rows.dp(this, 20);
        list.setPadding(pad, Rows.dp(this, 8), pad, Rows.dp(this, 8));
        ScrollView sv = new ScrollView(this);
        sv.addView(list);

        show(new AlertDialog.Builder(this, R.style.Theme_Bidhata_Dialog)
                .setTitle(R.string.sd_junk).setView(sv)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.sd_junk_review, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        // second, separate question: one stray tap must never delete anything
                        AlertDialog q = show(new AlertDialog.Builder(SdCardActivity.this, R.style.Theme_Bidhata_Dialog)
                                .setTitle(R.string.sd_junk)
                                .setMessage(getString(R.string.sd_junk_q, j.items.size(), total))
                                .setNegativeButton(android.R.string.cancel, null)
                                .setPositiveButton(R.string.sd_junk_delete, new DialogInterface.OnClickListener() {
                                    @Override public void onClick(DialogInterface d2, int w2) { started(jobs.clean(j)); }
                                }));
                        // Delete sits where "Delete..." was: a double tap must not reach it
                        final Button del = q.getButton(DialogInterface.BUTTON_POSITIVE);
                        del.setEnabled(false);
                        del.postDelayed(new Runnable() {
                            @Override public void run() { del.setEnabled(true); }
                        }, 1200);
                    }
                }));
    }

    // ---------------------------------------------------------------- format

    private void askFormat() {
        if (!ready(false)) return;
        if (card.mounted()) {
            // count first, so the question can say what would be lost
            started(jobs.count(card.id));
        } else {
            formatStep1(-1, false);
        }
    }

    private void formatStep1(long files, boolean more) {
        final String id = card.id;
        String what;
        if (card.mounted()) {
            try {
                StatFs s = new StatFs(card.internalPath);
                long total = s.getTotalBytes(), used = total - s.getAvailableBytes();
                what = getString(R.string.sd_format_what, Formatter.formatShortFileSize(this, used),
                        Formatter.formatShortFileSize(this, total));
            } catch (RuntimeException e) {
                what = Formatter.formatShortFileSize(this, card.diskSize);
            }
        } else {
            what = Formatter.formatShortFileSize(this, card.diskSize);
        }
        String label = card.fsLabel.isEmpty() ? getString(R.string.sd_no_label) : card.fsLabel;
        String count = files < 0 ? getString(R.string.sd_format_files_unknown)
                : getString(more ? R.string.sd_format_files_more : R.string.sd_format_files, String.valueOf(files));
        show(new AlertDialog.Builder(this, R.style.Theme_Bidhata_Dialog)
                .setTitle(getString(R.string.sd_format) + " " + label)
                .setMessage(getString(R.string.sd_format_q1, what, count))
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.sd_continue, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) { formatStep2(id); }
                }));
    }

    /** The word has to be typed: no sequence of taps alone can format the card. */
    private void formatStep2(final String id) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = Rows.dp(this, 20);
        box.setPadding(pad, Rows.dp(this, 8), pad, 0);
        TextView msg = new TextView(this);
        msg.setText(R.string.sd_format_q2);
        msg.setTextColor(getColor(R.color.text));
        msg.setTextSize(15);
        box.addView(msg);
        final EditText word = new EditText(this);
        word.setSingleLine(true);
        word.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        word.setHint(R.string.sd_format_word);
        box.addView(word);

        AlertDialog d = show(new AlertDialog.Builder(this, R.style.Theme_Bidhata_Dialog)
                .setTitle(R.string.sd_format).setView(box)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.sd_format_go, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface di, int w) {
                        if (typed(word)) started(jobs.format(id));
                    }
                }));
        final Button go = d.getButton(DialogInterface.BUTTON_POSITIVE);
        go.setEnabled(false);
        word.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(Editable e) { go.setEnabled(typed(word)); }
        });
    }

    private boolean typed(EditText e) {
        return getString(R.string.sd_format_word).equalsIgnoreCase(e.getText().toString().trim());
    }
}
