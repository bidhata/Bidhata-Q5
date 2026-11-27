package org.bidhata.voice;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.speech.tts.TextToSpeech;

import org.bidhata.voice.text.Script;

/** Answers Android's GET_SAMPLE_TEXT (the "Listen to an example" button in Settings). No UI. */
public class GetSampleTextActivity extends Activity {
    static String sample(String lang) {
        if (Script.BEN.equals(lang)) return "আমি বিধাতা ভয়েস। আজ আকাশ পরিষ্কার, চলো একটু হেঁটে আসি।";
        if (Script.HIN.equals(lang)) return "मैं विधाता वॉइस हूँ। आज मौसम बहुत सुहाना है, चलो थोड़ा टहल आते हैं।";
        return "This is Bidhata Voice. The sky is clear today, so let's go for a walk.";
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        String lang = Voice.normLang(getIntent().getStringExtra("language"));
        Intent r = new Intent();
        r.putExtra("sampleText", sample(lang == null ? Script.ENG : lang));
        setResult(lang == null ? TextToSpeech.LANG_NOT_SUPPORTED : TextToSpeech.LANG_AVAILABLE, r);
        finish();
    }
}
