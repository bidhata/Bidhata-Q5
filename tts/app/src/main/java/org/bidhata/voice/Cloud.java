package org.bidhata.voice;

import android.content.Context;
import android.media.MediaCodec;
import android.media.MediaFormat;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.util.Log;

import org.bidhata.voice.cloud.EdgeTts;
import org.bidhata.voice.cloud.Mp3Frames;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;

/**
 * The online voices (Microsoft Edge Read Aloud), shared by the TTS service and the audiobook
 * renderer. One connection is kept open between sentences and closed after a minute unused.
 *
 * Requests run on their own thread: the caller waits on a {@link Call} with a deadline of its own,
 * because a name lookup cannot be timed out. The MP3 is decoded frame by frame as it arrives, so
 * the first PCM is ready a few tens of milliseconds after the first bytes.
 *
 * When a request fails or brings no audio in time, the cloud counts as down for
 * {@link #DOWN_MS} and everything is read with the on-device voices meanwhile.
 */
final class Cloud {
    private static final String TAG = "BidhataVoice";
    static final int RATE = 24000;
    /** Without first audio after this long the piece is read offline. */
    static final long FIRST_AUDIO_MS = 3000;
    static final long DOWN_MS = 60 * 1000L;
    /** The connection is closed after this long unused (the service kept one 2 minutes in tests). */
    private static final long IDLE_CLOSE_MS = 60 * 1000L;

    /** End of a call's audio. */
    static final Object DONE = new Object();

    private static Cloud sInstance;

    static synchronized Cloud get(Context c) {
        if (sInstance == null) sInstance = new Cloud(c.getApplicationContext());
        return sInstance;
    }

    private final Context app;
    private final EdgeTts edge = new EdgeTts(EdgeTts.MP3_24K, 10000);
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor(new ThreadFactory() {
        @Override public Thread newThread(final Runnable r) {
            Thread t = new Thread(new Runnable() {
                @Override public void run() {
                    Process.setThreadPriority(Process.THREAD_PRIORITY_DEFAULT);
                    r.run();
                }
            }, "voice-cloud");
            t.setDaemon(true);
            return t;
        }
    });
    private volatile long downUntil;

    private Cloud(Context app) { this.app = app; }

    // --- when to use it -----------------------------------------------------------------------

    boolean connected() {
        ConnectivityManager cm = (ConnectivityManager) app.getSystemService(Context.CONNECTIVITY_SERVICE);
        NetworkInfo ni = cm == null ? null : cm.getActiveNetworkInfo();
        return ni != null && ni.isConnected();
    }

    /** Online voices switched on, a network up and no recent failure. */
    boolean usable() {
        return Prefs.online(app) && connected() && SystemClock.elapsedRealtime() >= downUntil;
    }

    void markDown(String why) {
        Log.w(TAG, "online voice down for " + DOWN_MS / 1000 + " s: " + why);
        downUntil = SystemClock.elapsedRealtime() + DOWN_MS;
        edge.abort();
    }

    boolean isDown() { return SystemClock.elapsedRealtime() < downUntil; }

    /** Settings samples try again at once instead of waiting out the down time. */
    void clearDown() { downUntil = 0; }

    /** Opens the connection ahead of the first sentence (DNS and TLS cost a second or two). */
    void warm() {
        if (!usable() || edge.isOpen()) return;
        worker.execute(new Runnable() {
            @Override public void run() {
                try {
                    edge.connect();
                    scheduleIdleClose();
                } catch (Exception e) {
                    Log.w(TAG, "online voice warm-up failed: " + e);
                }
            }
        });
    }

    private final Runnable idleClose = new Runnable() {
        @Override public void run() {
            long idle = edge.idleMs();
            if (idle < 0) return;
            if (idle >= IDLE_CLOSE_MS - 1000) {
                // closing a TLS socket talks to the network: never on the main thread
                new Thread(new Runnable() {
                    @Override public void run() { edge.abort(); }
                }, "voice-close").start();
                return;
            }
            main.postDelayed(this, IDLE_CLOSE_MS - idle);
        }
    };

    private void scheduleIdleClose() {
        main.removeCallbacks(idleClose);
        main.postDelayed(idleClose, IDLE_CLOSE_MS);
    }

    // --- speaking -----------------------------------------------------------------------------

    /** One request in flight: PCM chunks (short[], 24 kHz mono), then DONE or an Exception. */
    final class Call implements EdgeTts.Stop {
        final LinkedBlockingQueue<Object> out = new LinkedBlockingQueue<Object>();
        volatile boolean cancelled, running, finished;

        @Override public boolean stopped() { return cancelled; }

        /** Gives up: the connection is closed if the turn is still running (it cannot be stopped otherwise). */
        void cancel() {
            cancelled = true;
            if (running && !finished) edge.abort();
        }

        Object poll(long ms) throws InterruptedException { return out.poll(ms, TimeUnit.MILLISECONDS); }
    }

    /**
     * Starts speaking {@code text} with an online voice.
     * @param rate percent faster (+) or slower (-); the service takes -50 … +100
     */
    Call start(final String voice, final int rate, final String text) {
        final Call call = new Call();
        worker.execute(new Runnable() {
            @Override public void run() {
                if (call.cancelled) return;
                call.running = true;
                Decoder dec = null;
                try {
                    dec = new Decoder(call);
                    final Decoder d = dec;
                    final Mp3Frames frames = new Mp3Frames();
                    final Mp3Frames.Sink sink = new Mp3Frames.Sink() {
                        @Override public void frame(byte[] b, int off, int len, int sr, int samples) throws IOException {
                            d.frame(b, off, len, samples);
                        }
                    };
                    edge.speak(voice, Math.max(-50, Math.min(100, rate)), text, new EdgeTts.Audio() {
                        @Override public void data(String type, byte[] b, int off, int len) throws IOException {
                            frames.feed(b, off, len, sink);
                        }
                    }, call);
                    dec.finish();
                    call.finished = true;
                    call.out.add(DONE);
                } catch (Throwable t) {
                    call.finished = true;
                    call.out.add(t instanceof Exception ? t : new IOException(t.toString()));
                } finally {
                    if (dec != null) dec.release();
                    scheduleIdleClose();
                }
            }
        });
        return call;
    }

    /**
     * Speaks a whole piece and returns its PCM; for the audiobook, which needs no streaming.
     * Null if nothing came within the deadline or the request failed (the cloud is then down).
     */
    short[] speakAll(String voice, int rate, String text, Engine.Stop stop) throws InterruptedException {
        Call call = start(voice, rate, text);
        Pcm.Builder all = new Pcm.Builder();
        long deadline = SystemClock.elapsedRealtime() + FIRST_AUDIO_MS;
        boolean any = false;
        while (true) {
            if (stop.stopped()) { call.cancel(); return null; }
            Object o = call.poll(100);
            if (o == null) {
                if (!any && SystemClock.elapsedRealtime() > deadline) {
                    call.cancel();
                    markDown("no audio within " + FIRST_AUDIO_MS + " ms");
                    return null;
                }
                continue;
            }
            if (o == DONE) return all.build();
            if (o instanceof short[]) { any = true; all.add((short[]) o); continue; }
            markDown(String.valueOf(o));
            return null;
        }
    }

    /** MediaCodec MP3 decoding, one frame per input buffer; PCM goes to the call in ~0.1–0.2 s chunks. */
    private static final class Decoder {
        private static final long WAIT_US = 10000;
        private final Call call;
        private final MediaCodec codec;
        private final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        private int channels = 1, rate = RATE;
        private long pts;
        private short[] pend = new short[RATE / 5];
        private int pendLen;
        private boolean sentAny;

        Decoder(Call call) throws IOException {
            this.call = call;
            codec = MediaCodec.createDecoderByType("audio/mpeg");
            MediaFormat f = MediaFormat.createAudioFormat("audio/mpeg", RATE, 1);
            codec.configure(f, null, null, 0);
            codec.start();
        }

        void frame(byte[] b, int off, int len, int samples) throws IOException {
            while (true) {
                int i = codec.dequeueInputBuffer(WAIT_US);
                if (i >= 0) {
                    ByteBuffer in = codec.getInputBuffer(i);
                    in.clear();
                    in.put(b, off, len);
                    codec.queueInputBuffer(i, 0, len, pts, 0);
                    pts += samples * 1000000L / RATE;
                    break;
                }
                drain(false);
                if (call.cancelled) throw new IOException("stopped");
            }
            drain(false);
        }

        void finish() throws IOException {
            while (true) {
                int i = codec.dequeueInputBuffer(WAIT_US);
                if (i >= 0) { codec.queueInputBuffer(i, 0, 0, pts, MediaCodec.BUFFER_FLAG_END_OF_STREAM); break; }
                drain(false);
            }
            drain(true);
            flush();
        }

        private void drain(boolean toEnd) throws IOException {
            long until = SystemClock.elapsedRealtime() + 5000;
            while (true) {
                int o = codec.dequeueOutputBuffer(info, toEnd ? WAIT_US : 0);
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat f = codec.getOutputFormat();
                    channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                    rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                    continue;
                }
                if (o == MediaCodec.INFO_OUTPUT_BUFFERS_CHANGED) continue;
                if (o < 0) {
                    if (!toEnd) return;
                    if (SystemClock.elapsedRealtime() > until) throw new IOException("decoder did not finish");
                    continue;
                }
                ByteBuffer bb = codec.getOutputBuffer(o);
                if (bb != null && info.size > 0) {
                    bb.position(info.offset).limit(info.offset + info.size);
                    ShortBuffer sb = bb.slice().order(ByteOrder.nativeOrder()).asShortBuffer();
                    int n = sb.remaining() / channels;
                    for (int k = 0; k < n; k++) {
                        int v = 0;
                        for (int ch = 0; ch < channels; ch++) v += sb.get(k * channels + ch);
                        add((short) (v / channels));
                    }
                }
                codec.releaseOutputBuffer(o, false);
                if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) return;
            }
        }

        private void add(short s) {
            pend[pendLen++] = s;
            // the first chunk small, so playback can start at once; then ~0.2 s
            if (pendLen == pend.length || (!sentAny && pendLen >= RATE / 10)) flush();
        }

        private void flush() {
            if (pendLen == 0) return;
            short[] c = new short[pendLen];
            System.arraycopy(pend, 0, c, 0, pendLen);
            pendLen = 0;
            sentAny = true;
            call.out.add(rate == RATE ? c : Pcm.resample(c, rate, RATE));
        }

        void release() {
            try { codec.stop(); } catch (Exception ignored) { }
            codec.release();
        }
    }
}
