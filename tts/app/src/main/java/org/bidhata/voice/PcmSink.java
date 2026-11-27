package org.bidhata.voice;

import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.MediaMuxer;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Where rendered speech goes: an .m4a (AAC) file, or a .wav when no AAC encoder works. */
abstract class PcmSink {
    abstract void write(short[] pcm) throws IOException;
    /** Completes the file. */
    abstract void finish() throws IOException;
    /** Gives up; the caller deletes the file. */
    abstract void abort();

    /** Mono AAC-LC at 64 kbps in an MP4 container, streamed: nothing is held but the codec's buffers. */
    static final class Aac extends PcmSink {
        private static final String MIME = "audio/mp4a-latm";
        private static final long TIMEOUT_US = 10000;
        private final MediaCodec codec;
        private final MediaMuxer mux;
        private final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        private final int rate;
        private int track = -1;
        private boolean muxing;
        private long samples;

        Aac(File out, int rate) throws IOException {
            this.rate = rate;
            MediaFormat f = MediaFormat.createAudioFormat(MIME, rate, 1);
            f.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
            f.setInteger(MediaFormat.KEY_BIT_RATE, 64000);
            f.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384);
            MediaCodec c = MediaCodec.createEncoderByType(MIME);
            try {
                c.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
                c.start();
            } catch (RuntimeException e) {
                c.release();
                throw new IOException("AAC encoder refused " + rate + " Hz: " + e);
            }
            codec = c;
            try {
                mux = new MediaMuxer(out.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            } catch (IOException e) {
                codec.stop();
                codec.release();
                throw e;
            }
        }

        @Override void write(short[] pcm) throws IOException {
            try {
                int off = 0;
                while (off < pcm.length) {
                    int idx = codec.dequeueInputBuffer(TIMEOUT_US);
                    if (idx < 0) { drain(false); continue; }
                    ByteBuffer b = codec.getInputBuffer(idx);
                    b.clear();
                    b.order(ByteOrder.LITTLE_ENDIAN);
                    int n = Math.min(b.remaining() / 2, pcm.length - off);
                    b.asShortBuffer().put(pcm, off, n);
                    codec.queueInputBuffer(idx, 0, n * 2, samples * 1000000L / rate, 0);
                    samples += n;
                    off += n;
                    drain(false);
                }
            } catch (IllegalStateException e) {
                throw new IOException("AAC encoder failed: " + e);
            }
        }

        private void drain(boolean end) {
            int idle = 0;
            while (true) {
                int idx = codec.dequeueOutputBuffer(info, end ? TIMEOUT_US : 0);
                if (idx == MediaCodec.INFO_TRY_AGAIN_LATER) {
                    if (!end || ++idle > 200) return;     // 2 s without output at the end: give up waiting
                    continue;
                }
                if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    track = mux.addTrack(codec.getOutputFormat());
                    mux.start();
                    muxing = true;
                    continue;
                }
                if (idx < 0) continue;
                ByteBuffer out = codec.getOutputBuffer(idx);
                if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) info.size = 0;
                if (info.size > 0 && muxing && out != null) {
                    out.position(info.offset);
                    out.limit(info.offset + info.size);
                    mux.writeSampleData(track, out, info);
                }
                codec.releaseOutputBuffer(idx, false);
                if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) return;
            }
        }

        @Override void finish() throws IOException {
            try {
                int idx;
                while ((idx = codec.dequeueInputBuffer(TIMEOUT_US)) < 0) drain(false);
                codec.queueInputBuffer(idx, 0, 0, samples * 1000000L / rate, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                drain(true);
                if (!muxing) throw new IOException("AAC encoder produced nothing");
                mux.stop();
            } catch (IllegalStateException e) {
                throw new IOException("AAC encoder failed: " + e);
            } finally {
                release();
            }
        }

        @Override void abort() {
            try { if (muxing) mux.stop(); } catch (RuntimeException ignored) { }
            release();
        }

        private void release() {
            try { codec.stop(); } catch (RuntimeException ignored) { }
            codec.release();
            try { mux.release(); } catch (RuntimeException ignored) { }
        }
    }

    /** 16-bit mono WAV; the header's sizes are filled in at the end. */
    static final class Wav extends PcmSink {
        private final RandomAccessFile f;
        private final int rate;
        private long bytes;
        private final byte[] buf = new byte[8192];

        Wav(File out, int rate) throws IOException {
            this.rate = rate;
            f = new RandomAccessFile(out, "rw");
            f.setLength(0);
            f.write(new byte[44]);
        }

        @Override void write(short[] pcm) throws IOException {
            for (int off = 0; off < pcm.length; off += buf.length / 2) {
                int n = Math.min(buf.length / 2, pcm.length - off);
                Pcm.toBytes(pcm, off, n, buf);
                f.write(buf, 0, n * 2);
                bytes += n * 2;
            }
        }

        @Override void finish() throws IOException {
            ByteBuffer h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
            h.put("RIFF".getBytes("US-ASCII")).putInt((int) (36 + bytes)).put("WAVE".getBytes("US-ASCII"));
            h.put("fmt ".getBytes("US-ASCII")).putInt(16).putShort((short) 1).putShort((short) 1)
             .putInt(rate).putInt(rate * 2).putShort((short) 2).putShort((short) 16);
            h.put("data".getBytes("US-ASCII")).putInt((int) bytes);
            f.seek(0);
            f.write(h.array());
            f.close();
        }

        @Override void abort() {
            try { f.close(); } catch (IOException ignored) { }
        }
    }
}
