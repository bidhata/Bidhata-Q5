package org.bidhata.voice.text;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns book text into something a VITS voice can say: no markup, numbers and common
 * abbreviations written out in the language of the voice. Plain Java (host-tested).
 */
public final class TextNorm {
    private TextNorm() { }

    private static final Pattern TAG = Pattern.compile("<[^<>]{0,400}>");
    private static final Pattern URL = Pattern.compile("(?i)\\b(?:https?://|www\\.)\\S+");
    private static final Pattern FOOTNOTE = Pattern.compile("\\[\\d{1,3}\\]");
    private static final Pattern ENTITY = Pattern.compile("&(#[0-9]{1,7}|#[xX][0-9a-fA-F]{1,6}|[a-zA-Z]{2,8});");
    private static final Pattern MARKUP_RUNS = Pattern.compile("[*_#~`|^=]{2,}|(?m)^\\s*[#>*-]+\\s+");
    private static final Pattern SPACES = Pattern.compile("[ \\t\\x0B\\f\\u00A0\\u200B]+");

    /** Strips HTML/XML tags, entities, links, footnote marks and Markdown leftovers. */
    public static String clean(String s) {
        if (s == null) return "";
        s = TAG.matcher(s).replaceAll(" ");
        s = decodeEntities(s);
        s = URL.matcher(s).replaceAll(" ");
        s = FOOTNOTE.matcher(s).replaceAll("");
        s = MARKUP_RUNS.matcher(s).replaceAll(" ");
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\r') continue;
            if (c < 0x20 && c != '\n' && c != '\t') continue;
            if (c == '\u00AD' || c == '\uFEFF') continue;      // soft hyphen, BOM
            sb.append(c);
        }
        return SPACES.matcher(sb).replaceAll(" ").trim();
    }

    public static String decodeEntities(String s) {
        if (s.indexOf('&') < 0) return s;
        Matcher m = ENTITY.matcher(s);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String e = m.group(1), r;
            if (e.startsWith("#x") || e.startsWith("#X")) r = cp(Integer.parseInt(e.substring(2), 16));
            else if (e.startsWith("#")) r = cp(Integer.parseInt(e.substring(1)));
            else if (e.equals("amp")) r = "&";
            else if (e.equals("lt")) r = "<";
            else if (e.equals("gt")) r = ">";
            else if (e.equals("quot")) r = "\"";
            else if (e.equals("apos") || e.equals("rsquo") || e.equals("lsquo")) r = "'";
            else if (e.equals("ldquo") || e.equals("rdquo")) r = "\"";
            else if (e.equals("nbsp") || e.equals("ensp") || e.equals("emsp") || e.equals("thinsp")) r = " ";
            else if (e.equals("mdash")) r = "—";
            else if (e.equals("ndash")) r = "–";
            else if (e.equals("hellip")) r = "…";
            else r = " ";
            m.appendReplacement(sb, Matcher.quoteReplacement(r));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static String cp(int c) {
        if (c <= 0 || c > 0x10FFFF || (c >= 0xD800 && c <= 0xDFFF)) return " ";
        return new String(Character.toChars(c));
    }

    /** Bengali and Devanagari digits to ASCII, so one number parser serves all three languages. */
    public static String asciiDigits(String s) {
        StringBuilder sb = null;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i), d = 0;
            if (c >= '০' && c <= '৯') d = (char) ('0' + (c - '০'));
            else if (c >= '०' && c <= '९') d = (char) ('0' + (c - '०'));
            if (d != 0) {
                if (sb == null) sb = new StringBuilder(s);
                sb.setCharAt(i, d);
            }
        }
        return sb == null ? s : sb.toString();
    }

    // --- abbreviations ------------------------------------------------------------------------

    private static final String[][] ABBR_ENG = {
        {"Mr.", "Mister"}, {"Mrs.", "Missus"}, {"Ms.", "Miz"}, {"Dr.", "Doctor"}, {"Prof.", "Professor"},
        {"St.", "Saint"}, {"Mt.", "Mount"}, {"Jr.", "Junior"}, {"Sr.", "Senior"}, {"Capt.", "Captain"},
        {"Col.", "Colonel"}, {"Gen.", "General"}, {"Lt.", "Lieutenant"}, {"Sgt.", "Sergeant"},
        {"vs.", "versus"}, {"etc.", "et cetera"}, {"e.g.", "for example"}, {"i.e.", "that is"},
        {"approx.", "approximately"}, {"Fig.", "figure"}, {"Vol.", "volume"}, {"Ch.", "chapter"},
        {"Jan.", "January"}, {"Feb.", "February"}, {"Aug.", "August"}, {"Sept.", "September"},
        {"Oct.", "October"}, {"Nov.", "November"}, {"Dec.", "December"},
    };
    private static final String[][] ABBR_BEN = {
        {"ডঃ", "ডক্টর"}, {"ড.", "ডক্টর"}, {"ডা.", "ডাক্তার"}, {"মি.", "মিস্টার"}, {"মো.", "মোহাম্মদ"},
        {"খ্রি.পূ.", "খ্রিস্টপূর্ব"}, {"খ্রিঃপূঃ", "খ্রিস্টপূর্ব"}, {"খ্রি.", "খ্রিস্টাব্দ"}, {"খ্রিঃ", "খ্রিস্টাব্দ"},
        {"পৃ.", "পৃষ্ঠা"}, {"পৃঃ", "পৃষ্ঠা"}, {"বি.দ্র.", "বিশেষ দ্রষ্টব্য"}, {"কি.মি.", "কিলোমিটার"},
    };
    private static final String[][] ABBR_HIN = {
        {"डॉ.", "डॉक्टर"}, {"ई.पू.", "ईसा पूर्व"}, {"ई.", "ईसवी"}, {"पृ.", "पृष्ठ"}, {"कि.मी.", "किलोमीटर"},
        {"सं.", "संख्या"}, {"श्री.", "श्री"},
    };
    private static final Pattern ENG_NO = Pattern.compile("\\b[Nn]o\\.\\s*(?=\\d)");

    static String abbreviations(String s, String lang) {
        String[][] t = Script.BEN.equals(lang) ? ABBR_BEN : Script.HIN.equals(lang) ? ABBR_HIN : ABBR_ENG;
        for (String[] a : t) s = replaceWord(s, a[0], a[1]);
        if (Script.ENG.equals(lang)) s = ENG_NO.matcher(s).replaceAll("number ");
        return s;
    }

    /** Replaces an abbreviation only where it starts a word (no letter right before it). */
    private static String replaceWord(String s, String from, String to) {
        int i = s.indexOf(from);
        if (i < 0) return s;
        StringBuilder sb = new StringBuilder();
        int last = 0;
        while (i >= 0) {
            boolean start = i == 0 || !Character.isLetter(s.charAt(i - 1)) && !isMark(s.charAt(i - 1));
            if (start) {
                sb.append(s, last, i).append(to);
                last = i + from.length();
                // keep a space after the expansion when the abbreviation was glued to the next word
                if (last < s.length() && Character.isLetterOrDigit(s.charAt(last))) sb.append(' ');
            }
            i = s.indexOf(from, i + from.length());
        }
        sb.append(s, last, s.length());
        return sb.toString();
    }

    /** Indic vowel signs and other combining marks count as part of a word. */
    private static boolean isMark(char c) {
        int t = Character.getType(c);
        return t == Character.NON_SPACING_MARK || t == Character.COMBINING_SPACING_MARK;
    }

    // --- numbers ------------------------------------------------------------------------------

    private static final Pattern RANGE = Pattern.compile("(\\d)\\s*[-–—]\\s*(?=\\d)");
    private static final Pattern TIME = Pattern.compile("\\b(\\d{1,2}):(\\d{2})\\b");
    private static final Pattern CURRENCY = Pattern.compile("(₹|(?<![A-Za-z])Rs\\.?|(?<![A-Za-z])INR|৳|\\$|£|€)\\s*(?=\\d)");
    private static final Pattern NUMBER = Pattern.compile(
            "(\\d{1,3}(?:,\\d{2,3})+|\\d+)(?:\\.(\\d+))?(st|nd|rd|th)?(\\s*%)?");

    /** Cleans nothing; writes out abbreviations and numbers for the given language. */
    public static String normalize(String s, String lang) {
        if (lang == null) lang = Script.ENG;
        s = asciiDigits(s);
        s = abbreviations(s, lang);
        s = s.replace("&", " " + and(lang) + " ");
        s = RANGE.matcher(s).replaceAll("$1 " + Matcher.quoteReplacement(to(lang)) + " ");
        s = currency(s, lang);
        s = time(s, lang);
        s = numbers(s, lang);
        return SPACES.matcher(s).replaceAll(" ").trim();
    }

    /** Cleaning plus normalising, the whole pipeline for one run of text. */
    public static String prepare(String s, String lang) {
        return normalize(clean(s), lang);
    }

    /** "₹ 250" becomes "250 rupees": the unit word goes after the number, as it is said. */
    private static String currency(String s, String lang) {
        Matcher m = CURRENCY.matcher(s);
        StringBuilder sb = new StringBuilder();
        int last = 0;
        while (last < s.length() && m.find(last)) {
            int numEnd = m.end();
            while (numEnd < s.length() && (Character.isDigit(s.charAt(numEnd)) || s.charAt(numEnd) == ','
                    || (s.charAt(numEnd) == '.' && numEnd + 1 < s.length() && Character.isDigit(s.charAt(numEnd + 1))))) {
                numEnd++;
            }
            sb.append(s, last, m.start()).append(s, m.end(), numEnd)
              .append(' ').append(unitWord(m.group(1), lang));
            last = numEnd;
        }
        sb.append(s, last, s.length());
        return sb.toString();
    }

    private static String unitWord(String sym, String lang) {
        boolean bn = Script.BEN.equals(lang), hi = Script.HIN.equals(lang);
        if (sym.equals("$")) return bn ? "ডলার" : hi ? "डॉलर" : "dollars";
        if (sym.equals("£")) return bn ? "পাউন্ড" : hi ? "पाउंड" : "pounds";
        if (sym.equals("€")) return bn ? "ইউরো" : hi ? "यूरो" : "euros";
        if (sym.equals("৳")) return bn ? "টাকা" : hi ? "टका" : "taka";
        return bn ? "টাকা" : hi ? "रुपये" : "rupees";
    }

    private static String time(String s, String lang) {
        Matcher m = TIME.matcher(s);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            int h = Integer.parseInt(m.group(1)), min = Integer.parseInt(m.group(2));
            String r;
            if (h > 24 || min > 59) r = m.group();
            else if (min == 0) r = NumberWords.cardinal(h, lang) + (Script.ENG.equals(lang) ? " o'clock" : "");
            else if (min < 10 && Script.ENG.equals(lang)) r = NumberWords.cardinal(h, lang) + " oh " + NumberWords.cardinal(min, lang);
            else r = NumberWords.cardinal(h, lang) + " " + NumberWords.cardinal(min, lang);
            m.appendReplacement(sb, Matcher.quoteReplacement(r));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static String numbers(String s, String lang) {
        Matcher m = NUMBER.matcher(s);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String whole = m.group(1).replace(",", "");
            String frac = m.group(2);
            String ord = m.group(3);
            boolean pct = m.group(4) != null;
            String r;
            if (whole.length() > 15 || (whole.length() > 1 && whole.charAt(0) == '0' && frac == null)) {
                r = NumberWords.digits(whole, lang);           // phone numbers, codes
            } else {
                long n = Long.parseLong(whole);
                boolean plain = m.group(1).indexOf(',') < 0 && frac == null && ord == null && !pct;
                if (ord != null && Script.ENG.equals(lang)) r = NumberWords.ordinalEnglish(n);
                else if (plain && whole.length() == 4) r = NumberWords.year((int) n, lang);
                else r = NumberWords.cardinal(n, lang);
                if (ord != null && !Script.ENG.equals(lang)) r = r + " " + ord;
            }
            if (frac != null) r = r + " " + NumberWords.point(lang) + " " + NumberWords.digits(frac, lang);
            if (pct) r = r + " " + percent(lang);
            // keep words apart from neighbouring letters ("5kg" -> "five kg")
            int st = m.start(), en = m.end();
            String pre = st > 0 && Character.isLetter(s.charAt(st - 1)) ? " " : "";
            String post = en < s.length() && Character.isLetter(s.charAt(en)) ? " " : "";
            if (post.length() > 0 && !Script.ENG.equals(lang) && Script.of(s.charAt(en)) != Script.ENG) {
                // Bengali/Hindi suffixes stay on the number: ৫টি = পাঁচটি, ২১শে = একুশে
                post = "";
                if (r.endsWith("শ") && s.startsWith("শে", en)) r = r.substring(0, r.length() - 1);
            }
            m.appendReplacement(sb, Matcher.quoteReplacement(pre + r + post));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static String percent(String lang) {
        return Script.BEN.equals(lang) ? "শতাংশ" : Script.HIN.equals(lang) ? "प्रतिशत" : "percent";
    }

    private static String and(String lang) {
        return Script.BEN.equals(lang) ? "এবং" : Script.HIN.equals(lang) ? "और" : "and";
    }

    private static String to(String lang) {
        return Script.BEN.equals(lang) ? "থেকে" : Script.HIN.equals(lang) ? "से" : "to";
    }
}
