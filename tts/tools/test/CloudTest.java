import org.bidhata.voice.cloud.EdgeToken;
import org.bidhata.voice.cloud.EdgeTts;
import org.bidhata.voice.cloud.Mp3Frames;

import java.io.ByteArrayOutputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Random;

/**
 * Host check of the online voice client. Offline: the Sec-MS-GEC token against values from
 * edge-tts 7.3.1 (drm.generate_sec_ms_gec_v2), and the MP3 frame cutter. With "live": speaks a
 * Bengali sentence through the real service and saves the MP3.
 */
public class CloudTest {
    static int fails;

    static void check(boolean ok, String what) {
        if (!ok) { fails++; System.out.println("FAIL " + what); }
    }

    public static void main(String[] a) throws Exception {
        long[] ts = {0, 1700000000L, 1764300000L, 2000000000L};
        String[] want = {
            "52BC7A17B50DFEC9-28C4394775C8751CD2F6859C030C06DB1489ACAB3B3A7651831FC26895177ED6",
            "2CD23A2CA0B2595A-F3C846C370E05F9CC83ACC5F995C5F5D87A4D0F14CE8936A0F902E64099E38A2",
            "8CB225BB916E3AD7-97BC763EB1E1D334343D0E45B4177C1E42F93E2960936CA316CF6354335A9AB5",
            "2D62557F1142BC5D-FD9C30C68FF194A5EE6B45FEFC5E2BA1D1239F88A90569AB55CFFFAA7799F40E"};
        for (int i = 0; i < ts.length; i++) check(EdgeToken.forTime(ts[i]).equals(want[i]), "token " + ts[i]);
        check(EdgeTts.escape("a<b & 'c'\u000B").equals("a&lt;b &amp; &apos;c&apos; "), "escape");

        // 24 kHz 96 kbit/s MPEG-2 frames: 288 bytes each, fed in odd-sized pieces with junk in front
        ByteArrayOutputStream s = new ByteArrayOutputStream();
        s.write(new byte[] {1, 2, 3});
        for (int i = 0; i < 50; i++) {
            byte[] f = new byte[288];
            f[0] = (byte) 0xFF; f[1] = (byte) 0xF3; f[2] = (byte) 0xA4; f[3] = (byte) 0xC4;
            s.write(f);
        }
        check(frames(s.toByteArray(), new Random(1)) == 50, "mp3 frames");

        if (a.length > 0 && a[0].equals("live")) live(a.length > 1 ? a[1] : null);
        if (fails > 0) { System.out.println(fails + " cloud check(s) failed"); System.exit(1); }
        System.out.println("cloud: all checks passed");
    }

    static long frames(byte[] d, Random r) throws IOException {
        final long[] n = {0};
        Mp3Frames m = new Mp3Frames();
        Mp3Frames.Sink sink = new Mp3Frames.Sink() {
            @Override public void frame(byte[] b, int off, int len, int rate, int samples) {
                check(len == 288 && rate == 24000 && samples == 576, "frame fields");
                n[0]++;
            }
        };
        for (int p = 0; p < d.length; ) {
            int k = Math.min(d.length - p, 1 + r.nextInt(700));
            m.feed(d, p, k, sink);
            p += k;
        }
        return n[0];
    }

    static void live(String path) throws Exception {
        String text = "আজ সকালে বৃষ্টি হয়েছিল, তাই আমরা ঘরে বসে চা খেতে খেতে পুরনো দিনের গল্প করলাম।";
        EdgeTts t = new EdgeTts(EdgeTts.MP3_24K, 10000);
        final ByteArrayOutputStream mp3 = new ByteArrayOutputStream();
        final long[] first = {-1};
        final long t0 = System.currentTimeMillis();
        t.speak("bn-IN-TanishaaNeural", 0, text, new EdgeTts.Audio() {
            @Override public void data(String type, byte[] b, int off, int len) {
                if (first[0] < 0) first[0] = System.currentTimeMillis() - t0;
                check("audio/mpeg".equals(type), "content type " + type);
                mp3.write(b, off, len);
            }
        }, null);
        long total = System.currentTimeMillis() - t0;
        // a second sentence on the same connection
        final long[] second = {0};
        long t1 = System.currentTimeMillis();
        t.speak("bn-IN-BashkarNeural", 20, "একই সংযোগে দ্বিতীয় বাক্য।", new EdgeTts.Audio() {
            @Override public void data(String type, byte[] b, int off, int len) { second[0] += len; }
        }, null);
        long reuse = System.currentTimeMillis() - t1;
        t.abort();
        byte[] d = mp3.toByteArray();
        final long[] samples = {0};
        new Mp3Frames().feed(d, 0, d.length, new Mp3Frames.Sink() {
            @Override public void frame(byte[] b, int off, int len, int rate, int n) { samples[0] += n; }
        });
        System.out.printf("live: %d bytes, %.2f s of speech, first audio %d ms, all %d ms; reused connection: %d bytes in %d ms%n",
                d.length, samples[0] / 24000.0, first[0], total, second[0], reuse);
        check(samples[0] > 24000 * 3 && second[0] > 0, "live audio");
        if (path != null) {
            FileOutputStream f = new FileOutputStream(path);
            try { f.write(d); } finally { f.close(); }
            System.out.println("saved " + path);
        }
    }
}
