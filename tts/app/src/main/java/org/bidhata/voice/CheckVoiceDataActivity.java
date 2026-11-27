package org.bidhata.voice;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.speech.tts.TextToSpeech;

import java.util.ArrayList;

/** Answers Android's CHECK_TTS_DATA: which languages can be spoken (installed or online). No UI. */
public class CheckVoiceDataActivity extends Activity {
    private static final String[] ALL = {"ben-IND", "hin-IND", "eng-USA"};

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        VoiceStore.scan();
        ArrayList<String> have = BidhataTtsService.installedLocales(this);
        ArrayList<String> missing = new ArrayList<String>();
        for (String l : ALL) {
            boolean found = false;
            for (String h : have) if (h.startsWith(l.substring(0, 3))) found = true;
            if (!found) missing.add(l);
        }
        Intent r = new Intent();
        r.putStringArrayListExtra(TextToSpeech.Engine.EXTRA_AVAILABLE_VOICES, have);
        r.putStringArrayListExtra(TextToSpeech.Engine.EXTRA_UNAVAILABLE_VOICES, missing);
        setResult(have.isEmpty() ? TextToSpeech.Engine.CHECK_VOICE_DATA_FAIL : TextToSpeech.Engine.CHECK_VOICE_DATA_PASS, r);
        finish();
    }
}
