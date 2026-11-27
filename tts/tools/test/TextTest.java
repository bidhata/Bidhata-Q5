import java.io.File;
import java.io.FileOutputStream;
import java.util.HashSet;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.bidhata.voice.text.Book;
import org.bidhata.voice.text.NumberWords;
import org.bidhata.voice.text.Script;
import org.bidhata.voice.text.Splitter;
import org.bidhata.voice.text.TextNorm;

/** Host check of the text layer (no Android): run by tools/test-text.sh. */
public class TextTest {
    static int fails;

    static void eq(String what, Object got, Object want) {
        if (!String.valueOf(got).equals(String.valueOf(want))) {
            fails++;
            System.out.println("FAIL " + what + "\n  got:  " + got + "\n  want: " + want);
        }
    }

    static void ok(String what, boolean cond) {
        if (!cond) { fails++; System.out.println("FAIL " + what); }
    }

    public static void main(String[] a) throws Exception {
        // numbers
        eq("en 0", NumberWords.cardinal(0, Script.ENG), "zero");
        eq("en 21", NumberWords.cardinal(21, Script.ENG), "twenty one");
        eq("en 1234567", NumberWords.cardinal(1234567, Script.ENG),
                "one million two hundred thirty four thousand five hundred sixty seven");
        eq("en year", NumberWords.year(1998, Script.ENG), "nineteen ninety eight");
        eq("en year oh", NumberWords.year(1905, Script.ENG), "nineteen oh five");
        eq("en 2005", NumberWords.year(2005, Script.ENG), "two thousand five");
        eq("en ord", NumberWords.ordinalEnglish(22), "twenty second");
        eq("en ord 40", NumberWords.ordinalEnglish(40), "fortieth");
        eq("bn 25", NumberWords.cardinal(25, Script.BEN), "পঁচিশ");
        eq("bn 1,25,342", NumberWords.cardinal(125342, Script.BEN), "এক লাখ পঁচিশ হাজার তিনশো বিয়াল্লিশ");
        eq("bn crore", NumberWords.cardinal(30000000L, Script.BEN), "তিন কোটি");
        eq("bn year", NumberWords.year(1971, Script.BEN), "উনিশশো একাত্তর");
        eq("hi 99", NumberWords.cardinal(99, Script.HIN), "निन्यानवे");
        eq("hi 305", NumberWords.cardinal(305, Script.HIN), "तीन सौ पाँच");
        eq("hi 2,50,000", NumberWords.cardinal(250000, Script.HIN), "दो लाख पचास हज़ार");
        // the tables are data typed by hand: at least make sure nothing is missing or repeated
        for (String[] t : new String[][] {bn(), hi()}) {
            HashSet<String> seen = new HashSet<String>();
            for (String w : t) seen.add(w);
            eq("table size", t.length + "/" + seen.size(), "100/100");
        }

        // normaliser
        eq("norm en", TextNorm.prepare("Dr. Rao paid ₹1,500 on 12th May 1998 at 10:05.", Script.ENG),
                "Doctor Rao paid one thousand five hundred rupees on twelfth May nineteen ninety eight at ten oh five.");
        eq("norm en pct", TextNorm.prepare("It rose 3.5% (see <b>Fig. 2</b>) [12].", Script.ENG),
                "It rose three point five percent (see figure two ) .");
        eq("norm bn", TextNorm.prepare("ডঃ রায় ১৯৭১ সালে ২৫ টাকা দিলেন।", Script.BEN),
                "ডক্টর রায় উনিশশো একাত্তর সালে পঁচিশ টাকা দিলেন।");
        eq("norm bn suffix", TextNorm.prepare("২১শে ফেব্রুয়ারি ৫টি বই", Script.BEN), "একুশে ফেব্রুয়ারি পাঁচটি বই");
        eq("norm bn range", TextNorm.prepare("১০-২০ জন", Script.BEN), "দশ থেকে কুড়ি জন");
        eq("norm hi", TextNorm.prepare("डॉ. शर्मा ने ५० प्रतिशत, यानी 50% लिया।", Script.HIN),
                "डॉक्टर शर्मा ने पचास प्रतिशत, यानी पचास प्रतिशत लिया।");
        eq("norm phone", TextNorm.prepare("Call 0987.", Script.ENG), "Call zero nine eight seven.");
        eq("entities", TextNorm.clean("Tom &amp; Jerry&nbsp;&#8212; https://x.org/y ok"), "Tom & Jerry — ok");
        eq("no abbr inside word", TextNorm.prepare("FIRST.", Script.ENG), "FIRST.");

        // scripts
        eq("dominant bn", Script.dominant("আমি Bidhata ব্যবহার করি"), Script.BEN);
        eq("dominant none", Script.dominant("123, 456."), null);
        List<Script.Run> runs = Script.runs("আমি বই পড়ি। The end is near. ঠিক আছে", 3);
        eq("runs", runs, "[ben:আমি বই পড়ি। , eng:The end is near. , ben:ঠিক আছে]");
        eq("short run folds", Script.runs("আমি a বই", 3).size(), 1);
        // runs for the online voices
        eq("online: Latin name stays Bengali", Script.voiceRuns("আমি Rabindranath Tagore পড়ি।", Script.BEN, 40), "[ben:আমি Rabindranath Tagore পড়ি।]");
        eq("online: Bengali word in English", Script.voiceRuns("The word আমি means I.", Script.ENG, 40),
                "[eng:The word , ben:আমি , eng:means I.]");
        eq("online: long English stays English", Script.voiceRuns("আমি বলি। This sentence is long enough to be read in English.", Script.BEN, 40).size(), 2);
        eq("online: Hindi inside Bengali", Script.voiceRuns("আমি বলি नमस्ते আবার", Script.BEN, 40), "[ben:আমি বলি , hin:नमस्ते , ben:আবার]");
        eq("online: no letters", Script.voiceRuns("১২৩", Script.HIN, 40), "[hin:১২৩]");
        eq("danda neutral", Script.of('।'), null);

        // sentences and chunks
        eq("sentences", Splitter.sentences("He said hi. J. K. Rowling wrote it! আমি যাই। তুমি এসো॥ 3.5 is fine"),
                "[He said hi., J. K. Rowling wrote it!, আমি যাই।, তুমি এসো॥, 3.5 is fine]");
        String longS = "When the rain finally stopped, the children ran out into the street, shouting and laughing,"
                + " while their mothers watched from the doorways; nobody wanted to go back inside before dark.";
        List<String> ch = Splitter.chunks(longS, true);
        ok("first chunk short: " + ch.get(0), ch.get(0).length() <= Splitter.FIRST_CHUNK);
        eq("first chunk is the clause", ch.get(0), "When the rain finally stopped,");
        for (String c : ch) ok("chunk <= max: " + c, c.length() <= Splitter.MAX_CHUNK);
        StringBuilder joined = new StringBuilder();
        for (String c : ch) { if (joined.length() > 0) joined.append(' '); joined.append(c); }
        eq("chunks keep all text", joined, longS);
        List<String> ch2 = Splitter.chunks("Supercalifragilisticexpialidocious words without any commas keep going on and on for a long while", true);
        ok("first chunk words: " + ch2.get(0), ch2.get(0).length() <= Splitter.FIRST_CHUNK);
        eq("short text one chunk", Splitter.chunks("Hello there.", true), "[Hello there.]");

        // books
        File dir = new File(System.getProperty("java.io.tmpdir"), "bv-test-" + System.nanoTime());
        dir.mkdirs();
        File txt = new File(dir, "Story.txt");
        StringBuilder body = new StringBuilder("Front matter.\n\n");
        for (int i = 1; i <= 3; i++) {
            body.append("Chapter ").append(i).append("\n\n");
            for (int k = 0; k < 30; k++) body.append("Line ").append(k).append(" of chapter ").append(i).append(". ");
            body.append("\n\nPart of the story continues here without being a heading.\n\n");
        }
        write(txt, body.toString().getBytes("UTF-8"));
        Book tb = Book.open(txt);
        eq("txt chapters", tb.chapters.size(), 3);
        eq("txt chapter title", tb.chapters.get(1).title, "Chapter 2");

        File ep = new File(dir, "b.epub");
        ZipOutputStream z = new ZipOutputStream(new FileOutputStream(ep));
        put(z, "mimetype", "application/epub+zip");
        put(z, "META-INF/container.xml", "<?xml version='1.0'?><container><rootfiles>"
                + "<rootfile full-path=\"OEBPS/content.opf\" media-type=\"application/oebps-package+xml\"/></rootfiles></container>");
        put(z, "OEBPS/content.opf", "<package><metadata><dc:title>আমার বই</dc:title></metadata><manifest>"
                + "<item id='c1' href='Text/ch%201.xhtml' media-type='application/xhtml+xml'/>"
                + "<item id='c2' href='Text/ch2.xhtml' media-type='application/xhtml+xml'/>"
                + "<item id='css' href='s.css' media-type='text/css'/></manifest>"
                + "<spine><itemref idref='c2'/><itemref idref='c1'/></spine></package>");
        put(z, "OEBPS/Text/ch 1.xhtml", "<html><head><title>x</title><style>p{}</style></head><body><h1>প্রথম</h1>"
                + "<p>" + repeat("এক দুই তিন। ", 60) + "</p></body></html>");
        put(z, "OEBPS/Text/ch2.xhtml", "<html><body><h2>Second &amp; last</h2><p>" + repeat("Words here. ", 60)
                + "</p><p>New<br/>line</p></body></html>");
        z.close();
        Book eb = Book.open(ep);
        eq("epub title", eb.title, "আমার বই");
        eq("epub spine order", eb.chapters.get(0).title + "|" + eb.chapters.get(1).title, "Second & last|প্রথম");
        ok("epub text stripped", !eb.chapters.get(0).text.contains("<") && eb.chapters.get(0).text.contains("New\nline"));

        // line breaks inside a paragraph are wrapping, not sentence ends
        eq("html wrap", Book.htmlToText("<p>The rain\n   had stopped\nat last.</p>\n<p>Then\nsun.</p>"),
                "The rain had stopped at last.\nThen sun.");
        File wrapped = new File(dir, "Wrapped.txt");
        write(wrapped, ("The rain had\nstopped at last, and the\nchildren ran out.\n\nA new paragraph\nbegins here. "
                + repeat("More words follow. ", 30)).getBytes("UTF-8"));
        Book wb = Book.open(wrapped);
        List<String> ws = Splitter.sentences(wb.chapters.get(0).text);
        eq("txt unwrap", ws.get(0), "The rain had stopped at last, and the children ran out.");
        eq("txt paragraph kept", ws.get(1), "A new paragraph begins here.");

        System.out.println(fails == 0 ? "text tests: all passed" : "text tests: " + fails + " failed");
        System.exit(fails == 0 ? 0 : 1);
    }

    static String[] bn() { return get("BN"); }
    static String[] hi() { return get("HI"); }
    static String[] get(String f) {
        try {
            java.lang.reflect.Field fl = NumberWords.class.getDeclaredField(f);
            fl.setAccessible(true);
            return (String[]) fl.get(null);
        } catch (Exception e) { throw new RuntimeException(e); }
    }

    static String repeat(String s, int n) { StringBuilder b = new StringBuilder(); for (int i = 0; i < n; i++) b.append(s); return b.toString(); }

    static void put(ZipOutputStream z, String name, String body) throws Exception {
        z.putNextEntry(new ZipEntry(name));
        z.write(body.getBytes("UTF-8"));
        z.closeEntry();
    }

    static void write(File f, byte[] b) throws Exception {
        FileOutputStream o = new FileOutputStream(f);
        o.write(b);
        o.close();
    }
}
