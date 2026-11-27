package org.bidhata.voice;

import android.app.Activity;
import android.content.DialogInterface;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.List;

/** "Make audiobook": pick a book and a voice, start, watch, cancel. */
public class AudiobookActivity extends Activity implements AudiobookService.Listener {
    private static final int PICK = 1;

    private String bookPath;
    private String voiceId = "";
    private TextView bookSub, voiceSub, status;
    private ProgressBar bar;
    private View cancel;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (b != null) {
            bookPath = b.getString("book");
            voiceId = b.getString("voice", "");
        } else if (AudiobookService.hasJob(this)) {
            bookPath = AudiobookService.jobPath(this);
            voiceId = AudiobookService.jobVoice(this);
        }
        LinearLayout col = Ui.page(this, getString(R.string.ab_title));
        Ui.note(col, getString(R.string.ab_intro));

        bookSub = Ui.row(col, R.drawable.ic_book, getString(R.string.ab_book), null, new View.OnClickListener() {
            @Override public void onClick(View v) {
                startActivityForResult(new Intent(AudiobookActivity.this, PickBookActivity.class), PICK);
            }
        });
        voiceSub = Ui.row(col, R.drawable.ic_voice, getString(R.string.ab_voice), null, new View.OnClickListener() {
            @Override public void onClick(View v) { pickVoice(); }
        });
        Ui.button(col, getString(R.string.ab_start), new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (bookPath == null) {
                    Toast.makeText(AudiobookActivity.this, R.string.ab_need_book, Toast.LENGTH_SHORT).show();
                    return;
                }
                AudiobookService.start(AudiobookActivity.this, bookPath, voiceId);
            }
        });

        status = Ui.note(col, getString(R.string.ab_idle));
        bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        bar.setVisibility(View.GONE);
        col.addView(bar, new LinearLayout.LayoutParams(-1, Ui.dp(this, 16)));
        cancel = Ui.button2(col, getString(R.string.ab_cancel), new View.OnClickListener() {
            @Override public void onClick(View v) { AudiobookService.cancel(AudiobookActivity.this); }
        });
        cancel.setVisibility(View.GONE);
        refresh();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString("book", bookPath);
        out.putString("voice", voiceId);
    }

    @Override
    protected void onResume() {
        super.onResume();
        AudiobookService.setListener(this);   // updates only while visible
    }

    @Override
    protected void onPause() {
        AudiobookService.setListener(null);
        super.onPause();
    }

    @Override
    public void onStatus(String text, int percent, boolean running) {
        if (text != null) status.setText(text);
        bar.setVisibility(running ? View.VISIBLE : View.GONE);
        bar.setIndeterminate(running && percent < 0);
        if (percent >= 0) bar.setProgress(percent);
        cancel.setVisibility(running || AudiobookService.hasJob(this) ? View.VISIBLE : View.GONE);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        if (req == PICK && res == RESULT_OK && data != null) {
            bookPath = data.getStringExtra(PickBookActivity.EXTRA_PATH);
            refresh();
        }
    }

    private void refresh() {
        Ui.setSub(bookSub, bookPath == null ? getString(R.string.ab_book_none) : new File(bookPath).getName());
        Voice v = VoiceStore.byId(voiceId);
        Ui.setSub(voiceSub, v == null ? getString(R.string.ab_voice_auto) : v.name);
    }

    private void pickVoice() {
        final List<Voice> all = VoiceStore.all();
        CharSequence[] names = new CharSequence[all.size() + 1];
        names[0] = getString(R.string.ab_voice_auto);
        int checked = 0;
        for (int i = 0; i < all.size(); i++) {
            names[i + 1] = all.get(i).name;
            if (all.get(i).id.equals(voiceId)) checked = i + 1;
        }
        Ui.choose(this, getString(R.string.ab_voice), names, checked, new DialogInterface.OnClickListener() {
            @Override public void onClick(DialogInterface d, int which) {
                voiceId = which == 0 ? "" : all.get(which - 1).id;
                refresh();
            }
        });
    }
}
