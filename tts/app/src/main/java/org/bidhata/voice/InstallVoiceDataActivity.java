package org.bidhata.voice;

import android.app.Activity;
import android.os.Bundle;
import android.view.View;
import android.widget.LinearLayout;

import java.util.List;

/** Android's INSTALL_TTS_DATA: explains where voice folders go and shows what is installed. */
public class InstallVoiceDataActivity extends Activity {
    @Override
    protected void onResume() {
        super.onResume();
        build();
    }

    private void build() {
        LinearLayout col = Ui.page(this, getString(R.string.install_title));
        Ui.note(col, getString(R.string.install_body));
        Ui.section(col, getString(R.string.installed_now));
        List<Voice> vs = VoiceStore.scan();
        if (vs.isEmpty()) Ui.note(col, getString(R.string.none_installed, VoiceStore.root().getAbsolutePath()));
        for (Voice v : vs) Ui.row(col, R.drawable.ic_voice, v.name, v.dir.getAbsolutePath(), null);
        Ui.button(col, getString(R.string.rescan), new View.OnClickListener() {
            @Override public void onClick(View view) { build(); }
        });
    }
}
