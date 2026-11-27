package org.bidhata.voice;

import android.content.ComponentCallbacks2;
import android.media.AudioFormat;
import android.os.Bundle;
import android.os.Process;
import android.speech.tts.SynthesisCallback;
import android.speech.tts.SynthesisRequest;
import android.speech.tts.TextToSpeech;
import android.speech.tts.TextToSpeechService;
import android.util.Log;

import org.bidhata.voice.text.Script;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;

/**
 * The system text-to-speech engine: Bengali, Hindi and English with on-device sherpa-onnx voices.
 *
 * Start-up never waits for a model (Cool Reader gives an engine 10 s to bind, a model takes
 * 13–16 s to load): the last used voice starts loading in the background and a request that
 * arrives early waits for it inside onSynthesizeText, which Android allows.
 *
 * Within one request the pieces are rendered on a second thread, one ahead of playback, so the
 * next piece is being made while the current one plays. Finished pieces are cached for re-reads.
 */
public class BidhataTtsService extends TextToSpeechService {
    private static final String TAG = "BidhataVoice";
    /** Bundle extras for speak(): force a voice id / speaker (Settings samples). */
    public static final String EXTRA_VOICE = "org.bidhata.voice.VOICE";
    public static final String EXTRA_SPEAKER = "org.bidhata.voice.SPEAKER";

    /** audioAvailable() takes at most 8192 bytes on Android 6. */
    private static final int MAX_WRITE_SAMPLES = 4096;
    /** Pieces rendered ahead of playback within one request. */
    private static final int LOOKAHEAD = 2;

    private static final Object END = new Object();

    private ExecutorService synth;
    private volatile String[] language = {"", "", ""};
    private volatile Job current;

    /** One request; onStop() flips it. */
    private static final class Job implements Engine.Stop {
        volatile boolean stopped;
        @Override public boolean stopped() { return stopped; }
    }

    @Override
    public void onCreate() {
        // super.onCreate() calls onLoadLanguage() on the main thread: the voice list must be ready
        VoiceStore.scan();
        synth = Executors.newSingleThreadExecutor(new ThreadFactory() {
            @Override public Thread newThread(final Runnable r) {
                Thread t = new Thread(new Runnable() {
                    @Override public void run() {
                        // seconds of full CPU per piece: normal priority, or the reader's UI would stutter
                        Process.setThreadPriority(Process.THREAD_PRIORITY_DEFAULT);
                        r.run();
                    }
                }, "voice-synth");
                t.setDaemon(true);
                return t;
            }
        });
        // warm up the voice used last, before super.onCreate() asks for the system locale's one
        // (which would otherwise win: onLoadLanguage only preloads into an empty engine)
        Engine e = Engine.get(this);
        if (e.isEmpty()) {
            Voice v = VoiceStore.byId(Prefs.lastVoice(this));
            if (v == null) v = VoiceStore.forLang(this, Prefs.defaultLang(this));
            e.preload(v);
        }
        super.onCreate();
    }

    @Override
    public void onDestroy() {
        // the models stay: the next bind (a reader reconnecting) should not pay 15 s again;
        // the idle timer frees them
        Job j = current;
        if (j != null) j.stopped = true;
        synth.shutdown();
        super.onDestroy();
    }

    @Override
    public void onLowMemory() {
        super.onLowMemory();
        Engine.get(this).unloadAll();
        RenderCache.clear();
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) Engine.get(this).trim();
        if (level >= ComponentCallbacks2.TRIM_MEMORY_COMPLETE) onLowMemory();
    }

    // --- languages ----------------------------------------------------------------------------

    @Override
    protected int onIsLanguageAvailable(String lang, String country, String variant) {
        String l = Voice.normLang(lang);
        Voice v = l == null ? null : VoiceStore.forLang(this, l);
        if (v == null) return TextToSpeech.LANG_NOT_SUPPORTED;
        if (country != null && (country.equalsIgnoreCase(v.country3()) || country.equalsIgnoreCase(v.locale().getCountry()))) {
            return TextToSpeech.LANG_COUNTRY_AVAILABLE;
        }
        return TextToSpeech.LANG_AVAILABLE;
    }

    @Override
    protected String[] onGetLanguage() {
        if (language[0].length() == 0 && !VoiceStore.all().isEmpty()) {
            Voice v = VoiceStore.all().get(0);
            return new String[] {v.lang, v.country3(), ""};
        }
        return language;
    }

    @Override
    protected int onLoadLanguage(String lang, String country, String variant) {
        int status = onIsLanguageAvailable(lang, country, variant);
        if (status < 0) return status;
        Voice v = VoiceStore.forLang(this, Voice.normLang(lang));
        language = new String[] {v.lang, status == TextToSpeech.LANG_COUNTRY_AVAILABLE ? v.country3() : "", ""};
        // only warm up when nothing is there yet: readers often announce English for any book,
        // and swapping out the voice actually in use would cost 15 s on the next sentence
        Engine e = Engine.get(this);
        if (e.isEmpty()) e.preload(v);
        return status;
    }

    @Override
    protected java.util.Set<String> onGetFeaturesForLanguage(String lang, String country, String variant) {
        return new HashSet<String>();
    }

    // --- voices (API 21) ----------------------------------------------------------------------

    /** Voice names: "<pack id>" (saved speaker) or "<pack id>#<speaker>". */
    @Override
    public List<android.speech.tts.Voice> onGetVoices() {
        List<android.speech.tts.Voice> out = new ArrayList<android.speech.tts.Voice>();
        for (Voice v : VoiceStore.all()) {
            out.add(apiVoice(v.id, v));
            for (int sid : v.speakers) out.add(apiVoice(v.id + "#" + sid, v));
        }
        return out;
    }

    private static android.speech.tts.Voice apiVoice(String name, Voice v) {
        return new android.speech.tts.Voice(name, v.locale(), android.speech.tts.Voice.QUALITY_HIGH,
                android.speech.tts.Voice.LATENCY_VERY_HIGH, false, new HashSet<String>());
    }

    private static Voice voiceOf(String name) {
        if (name == null) return null;
        int hash = name.indexOf('#');
        return VoiceStore.byId(hash >= 0 ? name.substring(0, hash) : name);
    }

    private static int speakerOf(String name) {
        int hash = name == null ? -1 : name.indexOf('#');
        if (hash < 0) return -1;
        try { return Integer.parseInt(name.substring(hash + 1)); } catch (NumberFormatException e) { return -1; }
    }

    @Override
    public int onIsValidVoiceName(String name) {
        Voice v = voiceOf(name);
        int sid = speakerOf(name);
        return v != null && (sid < 0 || v.hasSpeaker(sid)) ? TextToSpeech.SUCCESS : TextToSpeech.ERROR;
    }

    @Override
    public int onLoadVoice(String name) {
        if (onIsValidVoiceName(name) != TextToSpeech.SUCCESS) return TextToSpeech.ERROR;
        Engine e = Engine.get(this);
        if (e.isEmpty()) e.preload(voiceOf(name));
        return TextToSpeech.SUCCESS;
    }

    @Override
    public String onGetDefaultVoiceNameFor(String lang, String country, String variant) {
        Voice v = VoiceStore.forLang(this, Voice.normLang(lang));
        return v == null ? null : v.id;
    }

    // --- speaking -----------------------------------------------------------------------------

    @Override
    protected void onStop() {
        Job j = current;
        if (j != null) j.stopped = true;
    }

    @Override
    protected void onSynthesizeText(SynthesisRequest req, SynthesisCallback cb) {
        final Job job = new Job();
        current = job;
        Engine engine = Engine.get(this);
        engine.liveBegin();
        try {
            speak(req, cb, job);
        } catch (Throwable t) {
            Log.e(TAG, "synthesis failed", t);
            if (!job.stopped) cb.error(TextToSpeech.ERROR_SYNTHESIS);
        } finally {
            job.stopped = true;   // ends the renderer thread if we left early
            engine.liveEnd();
            if (current == job) current = null;
        }
    }

    private void speak(SynthesisRequest req, SynthesisCallback cb, final Job job) throws InterruptedException {
        CharSequence cs = req.getCharSequenceText();
        String text = cs != null ? cs.toString() : req.getText();
        Bundle params = req.getParams();
        Voice prefer = voiceOf(req.getVoiceName());
        int sid = speakerOf(req.getVoiceName());
        if (params != null && params.containsKey(EXTRA_VOICE)) {
            Voice forced = VoiceStore.byId(params.getString(EXTRA_VOICE));
            if (forced != null) prefer = forced;
        }
        if (params != null && params.containsKey(EXTRA_SPEAKER)) sid = params.getInt(EXTRA_SPEAKER, -1);

        final List<Planner.Piece> pieces = Planner.plan(this, text == null ? "" : text, req.getLanguage(), prefer, sid);
        if (pieces.isEmpty()) {
            if (VoiceStore.all().isEmpty()) {
                cb.error(TextToSpeech.ERROR_NOT_INSTALLED_YET);
            } else if (cb.start(16000, AudioFormat.ENCODING_PCM_16BIT, 1) == TextToSpeech.SUCCESS) {
                cb.done();   // nothing to say (only spaces or markup)
            }
            return;
        }
        final int outRate = pieces.get(0).voice.sampleRate;
        float speed = req.getSpeechRate() / 100f * Prefs.rate(this) / 100f;
        final float spd = Math.max(0.5f, Math.min(3f, speed));

        if (cb.start(outRate, AudioFormat.ENCODING_PCM_16BIT, 1) != TextToSpeech.SUCCESS) return;

        final ArrayBlockingQueue<Object> q = new ArrayBlockingQueue<Object>(LOOKAHEAD);
        final Engine engine = Engine.get(this);
        synth.execute(new Runnable() {
            @Override public void run() { render(engine, pieces, spd, outRate, q, job); }
        });

        while (true) {
            Object o = q.poll(100, TimeUnit.MILLISECONDS);
            if (job.stopped) return;
            if (o == null) continue;
            if (o == END) break;
            if (o instanceof Integer) { cb.error((Integer) o); return; }
            if (!write(cb, (short[]) o, job)) return;
        }
        cb.done();
    }

    /** Renders the pieces in order on the synthesis thread, at most LOOKAHEAD ahead of playback. */
    private static void render(Engine engine, List<Planner.Piece> pieces, float speed, int outRate,
                               ArrayBlockingQueue<Object> q, Job job) {
        Object last = END;
        try {
            for (Planner.Piece p : pieces) {
                if (job.stopped) return;
                String key = RenderCache.key(p.voice, p.sid, speed, p.text);
                short[] pcm = RenderCache.get(key);
                if (pcm == null) {
                    pcm = renderOne(engine, p, speed, job);
                    if (pcm == null) return;            // stopped while waiting for the voice
                    // kept even when stopped meanwhile: pause and resume in a reader sends the
                    // same sentence again, which then starts at once
                    RenderCache.put(key, pcm);
                    if (job.stopped) return;
                }
                if (p.voice.sampleRate != outRate) pcm = Pcm.resample(pcm, p.voice.sampleRate, outRate);
                if (!offer(q, pcm, job)) return;
            }
        } catch (Throwable t) {
            Log.e(TAG, "render failed", t);
            last = TextToSpeech.ERROR_SYNTHESIS;
        }
        offer(q, last, job);
    }

    private static short[] renderOne(Engine engine, Planner.Piece p, float speed, Job job) throws Exception {
        for (int attempt = 0; attempt < 3; attempt++) {
            if (engine.await(p.voice, job) == null) return null;
            try {
                // no stop callback: sherpa checks it only between its own sentences, so it would
                // save little and throw away a piece that is nearly done
                short[] pcm = engine.generate(p.voice, p.sid, speed, p.text, null);
                if (pcm == null) throw new IllegalStateException("no audio for: " + p.text);
                return pcm;
            } catch (Engine.NotLoadedException e) {
                // unloaded between await and generate (low memory): load again
            }
        }
        throw new IllegalStateException("voice keeps getting unloaded: " + p.voice.id);
    }

    private static boolean offer(ArrayBlockingQueue<Object> q, Object o, Job job) {
        try {
            while (!job.stopped) if (q.offer(o, 100, TimeUnit.MILLISECONDS)) return true;
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
        return false;
    }

    /** Hands audio to Android in pieces of at most 8 KB; false once the request was stopped. */
    private static boolean write(SynthesisCallback cb, short[] pcm, Job job) {
        byte[] buf = new byte[MAX_WRITE_SAMPLES * 2];
        for (int off = 0; off < pcm.length; off += MAX_WRITE_SAMPLES) {
            if (job.stopped) return false;
            int n = Math.min(MAX_WRITE_SAMPLES, pcm.length - off);
            Pcm.toBytes(pcm, off, n, buf);
            if (cb.audioAvailable(buf, 0, n * 2) != TextToSpeech.SUCCESS) {
                job.stopped = true;
                return false;
            }
        }
        return true;
    }

    /** For CheckVoiceData: the locales we can speak, as "ben-IND". */
    static ArrayList<String> installedLocales() {
        ArrayList<String> out = new ArrayList<String>();
        for (String l : new String[] {Script.BEN, Script.HIN, Script.ENG}) {
            List<Voice> vs = VoiceStore.ofLang(l);
            if (!vs.isEmpty()) out.add(l + "-" + vs.get(0).country3());
        }
        return out;
    }
}
