package org.bidhata.voice.text;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URLDecoder;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * A book split into chapters, from a .txt or an .epub. EPUB is read with plain java.util.zip:
 * container.xml, then the OPF spine in reading order, each XHTML file stripped to text.
 * Plain Java (host-tested).
 */
public final class Book {
    public static final class Chapter {
        public final String title;
        public final String text;
        public Chapter(String title, String text) { this.title = title; this.text = text; }
    }

    public final String title;
    public final List<Chapter> chapters;

    public Book(String title, List<Chapter> chapters) { this.title = title; this.chapters = chapters; }

    /** Chapters shorter than this (cover, copyright page) are joined to the next one. */
    static final int MIN_CHAPTER = 400;
    /** A text file without chapter headings is cut into parts of about this many characters. */
    static final int TXT_PART = 25000;

    public static Book open(File f) throws IOException {
        String name = f.getName().toLowerCase(java.util.Locale.ROOT);
        if (name.endsWith(".epub")) return epub(f);
        return txt(f);
    }

    // --- plain text ---------------------------------------------------------------------------

    private static final String NUM_WORD = "(?:one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve"
            + "|thirteen|fourteen|fifteen|sixteen|seventeen|eighteen|nineteen|twenty|thirty|forty|fifty)(?:[- ][a-z]+)?";
    /** "Chapter 3", "PART IV", "Chapter Twenty-One: …", "অধ্যায় ৩", "अध्याय 2"; never a line ending like a sentence. */
    private static final Pattern HEADING = Pattern.compile(
            "(?im)^[ \\t]*((?:chapter|part|book)\\s+(?:[0-9]+|[ivxlc]+|" + NUM_WORD + ")\\b[^\\n]{0,60}"
            + "|(?:অধ্যা\u09DF|অধ্যা\u09AF\u09BC|পরিচ্ছেদ|পর্ব|अध्याय|भाग)\\s*[^\\n]{0,60})(?<![.,;!?])[ \\t]*$");

    static Book txt(File f) throws IOException {
        String text = decode(readAll(new FileInputStream(f)));
        String title = f.getName().replaceFirst("\\.[^.]*$", "");
        return new Book(title, splitText(text));
    }

    static List<Chapter> splitText(String text) {
        text = text.replace("\r\n", "\n").replace('\r', '\n');
        List<Chapter> out = new ArrayList<Chapter>();
        Matcher m = HEADING.matcher(text);
        List<int[]> heads = new ArrayList<int[]>();
        while (m.find()) heads.add(new int[] {m.start(), m.end()});
        if (heads.size() >= 2) {
            if (heads.get(0)[0] > 0) add(out, "Opening", text.substring(0, heads.get(0)[0]));
            for (int i = 0; i < heads.size(); i++) {
                int[] h = heads.get(i);
                int end = i + 1 < heads.size() ? heads.get(i + 1)[0] : text.length();
                add(out, text.substring(h[0], h[1]).trim(), text.substring(h[1], end));
            }
        } else {
            int part = 1, pos = 0;
            while (pos < text.length()) {
                int end = Math.min(text.length(), pos + TXT_PART);
                if (end < text.length()) {
                    int para = text.indexOf("\n\n", end);
                    int nl = text.indexOf('\n', end);
                    end = para >= 0 && para < end + 8000 ? para : nl >= 0 && nl < end + 4000 ? nl : end;
                }
                add(out, "Part " + part++, text.substring(pos, end));
                pos = end;
            }
        }
        return merge(out);
    }

    private static final Pattern WRAP = Pattern.compile("(?<=\\S)[ \\t]*\\n(?=[ \\t]*\\S)");

    /**
     * Joins hard-wrapped lines: a single line break inside a paragraph becomes a space, blank
     * lines stay paragraph breaks. The splitter treats a line break as the end of a sentence.
     */
    static String unwrap(String text) {
        return WRAP.matcher(text).replaceAll(" ");
    }

    private static void add(List<Chapter> out, String title, String text) {
        String t = unwrap(text).trim();
        if (t.length() > 0) out.add(new Chapter(title, t));
    }

    /** Joins chapters that are too short to stand alone with the one after them. */
    static List<Chapter> merge(List<Chapter> in) {
        List<Chapter> out = new ArrayList<Chapter>();
        Chapter carry = null;
        for (Chapter c : in) {
            if (carry != null) { c = new Chapter(carry.title, carry.text + "\n\n" + c.text); carry = null; }
            if (c.text.length() < MIN_CHAPTER) carry = c;
            else out.add(c);
        }
        if (carry != null) {
            if (out.isEmpty()) out.add(carry);
            else {
                Chapter last = out.remove(out.size() - 1);
                out.add(new Chapter(last.title, last.text + "\n\n" + carry.text));
            }
        }
        return out;
    }

    // --- EPUB ---------------------------------------------------------------------------------

    private static final Pattern ROOTFILE = Pattern.compile("<(?:\\w+:)?rootfile\\b[^>]*full-path\\s*=\\s*[\"']([^\"']+)[\"']");
    private static final Pattern ITEM = Pattern.compile("<(?:\\w+:)?item\\b[^>]*>");
    private static final Pattern ITEMREF = Pattern.compile("<(?:\\w+:)?itemref\\b[^>]*>");
    private static final Pattern TITLE = Pattern.compile("(?s)<dc:title\\b[^>]*>(.*?)</dc:title>");
    private static final Pattern HEAD_TAG = Pattern.compile("(?is)<h([1-3])\\b[^>]*>(.*?)</h\\1>");
    private static final Pattern HTML_TITLE = Pattern.compile("(?is)<title\\b[^>]*>(.*?)</title>");

    static String attr(String tag, String name) {
        Matcher m = Pattern.compile("\\b" + name + "\\s*=\\s*(\"([^\"]*)\"|'([^']*)')").matcher(tag);
        if (!m.find()) return null;
        return m.group(2) != null ? m.group(2) : m.group(3);
    }

    static Book epub(File f) throws IOException {
        ZipFile zip = new ZipFile(f);
        try {
            String container = entry(zip, "META-INF/container.xml");
            if (container == null) throw new IOException("not an EPUB: no META-INF/container.xml");
            Matcher rm = ROOTFILE.matcher(container);
            if (!rm.find()) throw new IOException("EPUB without a package file");
            String opfPath = rm.group(1);
            String opf = entry(zip, opfPath);
            if (opf == null) throw new IOException("EPUB package file missing: " + opfPath);
            String base = opfPath.contains("/") ? opfPath.substring(0, opfPath.lastIndexOf('/') + 1) : "";

            Map<String, String> hrefs = new HashMap<String, String>();
            Matcher im = ITEM.matcher(opf);
            while (im.find()) {
                String id = attr(im.group(), "id"), href = attr(im.group(), "href");
                String type = attr(im.group(), "media-type");
                if (id == null || href == null) continue;
                if (type != null && !type.contains("html") && !type.contains("xml")) continue;
                hrefs.put(id, href);
            }
            String title = null;
            Matcher tm = TITLE.matcher(opf);
            if (tm.find()) title = TextNorm.clean(tm.group(1));
            if (title == null || title.length() == 0) title = f.getName().replaceFirst("\\.[^.]*$", "");

            List<Chapter> chapters = new ArrayList<Chapter>();
            Matcher sm = ITEMREF.matcher(opf);
            int n = 0;
            while (sm.find()) {
                String linear = attr(sm.group(), "linear");
                if ("no".equals(linear)) continue;
                String href = hrefs.get(attr(sm.group(), "idref"));
                if (href == null) continue;
                String html = entry(zip, resolve(base, href));
                if (html == null) continue;
                n++;
                String ct = chapterTitle(html);
                String text = htmlToText(html);
                if (text.length() == 0) continue;
                chapters.add(new Chapter(ct != null ? ct : "Chapter " + n, text));
            }
            if (chapters.isEmpty()) throw new IOException("EPUB has no readable text");
            return new Book(title, merge(chapters));
        } finally {
            zip.close();
        }
    }

    static String resolve(String base, String href) {
        int hash = href.indexOf('#');
        if (hash >= 0) href = href.substring(0, hash);
        try { href = URLDecoder.decode(href.replace("+", "%2B"), "UTF-8"); } catch (Exception ignored) { }
        String p = base + href;
        // fold "dir/../x" and "./x"
        List<String> parts = new ArrayList<String>();
        for (String s : p.split("/")) {
            if (s.isEmpty() || s.equals(".")) continue;
            if (s.equals("..")) { if (!parts.isEmpty()) parts.remove(parts.size() - 1); }
            else parts.add(s);
        }
        StringBuilder sb = new StringBuilder();
        for (String s : parts) { if (sb.length() > 0) sb.append('/'); sb.append(s); }
        return sb.toString();
    }

    static String chapterTitle(String html) {
        Matcher m = HEAD_TAG.matcher(html);
        if (m.find()) {
            String t = TextNorm.clean(m.group(2));
            if (t.length() > 0 && t.length() <= 80) return t;
        }
        m = HTML_TITLE.matcher(html);
        if (m.find()) {
            String t = TextNorm.clean(m.group(1));
            if (t.length() > 0 && t.length() <= 80) return t;
        }
        return null;
    }

    private static final Pattern DROP = Pattern.compile("(?is)<(head|script|style|svg|math)\\b.*?</\\1\\s*>");
    private static final Pattern COMMENT = Pattern.compile("(?s)<!--.*?-->");
    private static final Pattern BLOCK = Pattern.compile(
            "(?i)<(?:/?(?:p|div|h[1-6]|li|tr|blockquote|section|article|dd|dt|pre)\\b[^>]*|br\\s*/?)>");
    private static final Pattern BLANKS = Pattern.compile("[ \\t]*\\n[ \\t\\n]*");

    /** XHTML to plain text: block elements become line breaks, everything else is dropped. */
    public static String htmlToText(String html) {
        html = COMMENT.matcher(html).replaceAll(" ");
        html = DROP.matcher(html).replaceAll(" ");
        // line breaks in the source are only wrapping; the block tags decide where lines end
        html = html.replaceAll("\\s+", " ");
        html = BLOCK.matcher(html).replaceAll("\n");
        String t = TextNorm.decodeEntities(html.replaceAll("<[^>]*>", ""));
        t = t.replace('\u00A0', ' ').replaceAll("[ \\t]+", " ");
        return BLANKS.matcher(t).replaceAll("\n").trim();
    }

    // --- bytes --------------------------------------------------------------------------------

    private static String entry(ZipFile zip, String name) throws IOException {
        ZipEntry e = zip.getEntry(name);
        if (e == null) {
            // some books differ in case from their own manifest
            java.util.Enumeration<? extends ZipEntry> all = zip.entries();
            while (all.hasMoreElements()) {
                ZipEntry z = all.nextElement();
                if (z.getName().equalsIgnoreCase(name)) { e = z; break; }
            }
            if (e == null) return null;
        }
        return decode(readAll(zip.getInputStream(e)));
    }

    static byte[] readAll(InputStream in) throws IOException {
        try {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] b = new byte[16384];
            int k;
            while ((k = in.read(b)) > 0) bo.write(b, 0, k);
            return bo.toByteArray();
        } finally {
            in.close();
        }
    }

    /** UTF-8 (with or without BOM) or UTF-16 by BOM; anything not valid UTF-8 is read as Windows-1252. */
    static String decode(byte[] b) {
        if (b.length >= 2 && (b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xFE) return new String(b, 2, b.length - 2, Charset.forName("UTF-16LE"));
        if (b.length >= 2 && (b[0] & 0xFF) == 0xFE && (b[1] & 0xFF) == 0xFF) return new String(b, 2, b.length - 2, Charset.forName("UTF-16BE"));
        int off = b.length >= 3 && (b[0] & 0xFF) == 0xEF && (b[1] & 0xFF) == 0xBB && (b[2] & 0xFF) == 0xBF ? 3 : 0;
        CharsetDecoder d = Charset.forName("UTF-8").newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT);
        try {
            return d.decode(ByteBuffer.wrap(b, off, b.length - off)).toString();
        } catch (java.nio.charset.CharacterCodingException e) {
            return new String(b, Charset.forName("windows-1252"));
        }
    }
}
