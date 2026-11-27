package org.bidhata.voice.text;

/**
 * Numbers to words in Bengali, Hindi and English. Bengali and Hindi count in the Indian way
 * (hundred, thousand, lakh, crore). Both 0–99 tables are irregular and are kept as plain data;
 * they want a native speaker's read-through before release. Plain Java (host-tested).
 */
public final class NumberWords {
    private NumberWords() { }

    static final String[] BN = {
        "শূন্য", "এক", "দুই", "তিন", "চার", "পাঁচ", "ছয়", "সাত", "আট", "নয়",
        "দশ", "এগারো", "বারো", "তেরো", "চোদ্দ", "পনেরো", "ষোলো", "সতেরো", "আঠারো", "উনিশ",
        "কুড়ি", "একুশ", "বাইশ", "তেইশ", "চব্বিশ", "পঁচিশ", "ছাব্বিশ", "সাতাশ", "আঠাশ", "ঊনত্রিশ",
        "ত্রিশ", "একত্রিশ", "বত্রিশ", "তেত্রিশ", "চৌত্রিশ", "পঁয়ত্রিশ", "ছত্রিশ", "সাঁইত্রিশ", "আটত্রিশ", "ঊনচল্লিশ",
        "চল্লিশ", "একচল্লিশ", "বিয়াল্লিশ", "তেতাল্লিশ", "চুয়াল্লিশ", "পঁয়তাল্লিশ", "ছেচল্লিশ", "সাতচল্লিশ", "আটচল্লিশ", "ঊনপঞ্চাশ",
        "পঞ্চাশ", "একান্ন", "বাহান্ন", "তিপ্পান্ন", "চুয়ান্ন", "পঞ্চান্ন", "ছাপ্পান্ন", "সাতান্ন", "আটান্ন", "ঊনষাট",
        "ষাট", "একষট্টি", "বাষট্টি", "তেষট্টি", "চৌষট্টি", "পঁয়ষট্টি", "ছেষট্টি", "সাতষট্টি", "আটষট্টি", "ঊনসত্তর",
        "সত্তর", "একাত্তর", "বাহাত্তর", "তিয়াত্তর", "চুয়াত্তর", "পঁচাত্তর", "ছিয়াত্তর", "সাতাত্তর", "আটাত্তর", "ঊনআশি",
        "আশি", "একাশি", "বিরাশি", "তিরাশি", "চুরাশি", "পঁচাশি", "ছিয়াশি", "সাতাশি", "অষ্টআশি", "ঊননব্বই",
        "নব্বই", "একানব্বই", "বিরানব্বই", "তিরানব্বই", "চুরানব্বই", "পঁচানব্বই", "ছিয়ানব্বই", "সাতানব্বই", "আটানব্বই", "নিরানব্বই",
    };
    /** Spoken hundreds: একশো, দুশো … নশো. */
    static final String[] BN_HUNDREDS = {
        "", "একশো", "দুশো", "তিনশো", "চারশো", "পাঁচশো", "ছশো", "সাতশো", "আটশো", "নশো",
    };

    static final String[] HI = {
        "शून्य", "एक", "दो", "तीन", "चार", "पाँच", "छह", "सात", "आठ", "नौ",
        "दस", "ग्यारह", "बारह", "तेरह", "चौदह", "पंद्रह", "सोलह", "सत्रह", "अठारह", "उन्नीस",
        "बीस", "इक्कीस", "बाईस", "तेईस", "चौबीस", "पच्चीस", "छब्बीस", "सत्ताईस", "अट्ठाईस", "उनतीस",
        "तीस", "इकतीस", "बत्तीस", "तैंतीस", "चौंतीस", "पैंतीस", "छत्तीस", "सैंतीस", "अड़तीस", "उनतालीस",
        "चालीस", "इकतालीस", "बयालीस", "तैंतालीस", "चवालीस", "पैंतालीस", "छियालीस", "सैंतालीस", "अड़तालीस", "उनचास",
        "पचास", "इक्यावन", "बावन", "तिरेपन", "चौवन", "पचपन", "छप्पन", "सत्तावन", "अट्ठावन", "उनसठ",
        "साठ", "इकसठ", "बासठ", "तिरसठ", "चौंसठ", "पैंसठ", "छियासठ", "सड़सठ", "अड़सठ", "उनहत्तर",
        "सत्तर", "इकहत्तर", "बहत्तर", "तिहत्तर", "चौहत्तर", "पचहत्तर", "छिहत्तर", "सतहत्तर", "अठहत्तर", "उनासी",
        "अस्सी", "इक्यासी", "बयासी", "तिरासी", "चौरासी", "पचासी", "छियासी", "सत्तासी", "अट्ठासी", "नवासी",
        "नब्बे", "इक्यानवे", "बानवे", "तिरानवे", "चौरानवे", "पंचानवे", "छियानवे", "सत्तानवे", "अट्ठानवे", "निन्यानवे",
    };

    private static final String[] EN_ONES = {
        "zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine",
        "ten", "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen",
    };
    private static final String[] EN_TENS = {
        "", "", "twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety",
    };

    /** Cardinal number in words; lang is Script.BEN, HIN or ENG. */
    public static String cardinal(long n, String lang) {
        if (n < 0) return minus(lang) + " " + cardinal(-n, lang);
        if (Script.BEN.equals(lang)) return indian(n, BN, true);
        if (Script.HIN.equals(lang)) return indian(n, HI, false);
        return english(n);
    }

    /** A four-digit year the way it is said: 1998 = nineteen ninety eight / উনিশশো আটানব্বই. */
    public static String year(int y, String lang) {
        if (y < 1100 || y > 2099 || (y >= 2000 && y < 2010) || (y % 100 == 0 && y % 1000 == 0)) {
            return cardinal(y, lang);
        }
        int hi = y / 100, lo = y % 100;
        if (Script.BEN.equals(lang)) return BN[hi] + "শো" + (lo == 0 ? "" : " " + BN[lo]);
        if (Script.HIN.equals(lang)) return HI[hi] + " सौ" + (lo == 0 ? "" : " " + HI[lo]);
        if (lo == 0) return english(hi) + " hundred";
        return english(hi) + " " + (lo < 10 ? "oh " + EN_ONES[lo] : english(lo));
    }

    /** Each digit on its own (phone numbers, long codes). */
    public static String digits(String ds, String lang) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < ds.length(); i++) {
            int d = ds.charAt(i) - '0';
            if (d < 0 || d > 9) continue;
            if (sb.length() > 0) sb.append(' ');
            sb.append(cardinal(d, lang));
        }
        return sb.toString();
    }

    /** English ordinal: 1 = first, 22 = twenty second. */
    public static String ordinalEnglish(long n) {
        String c = english(n);
        int sp = c.lastIndexOf(' ');
        String head = sp < 0 ? "" : c.substring(0, sp + 1);
        String last = sp < 0 ? c : c.substring(sp + 1);
        String o;
        if (last.equals("one")) o = "first";
        else if (last.equals("two")) o = "second";
        else if (last.equals("three")) o = "third";
        else if (last.equals("five")) o = "fifth";
        else if (last.equals("eight")) o = "eighth";
        else if (last.equals("nine")) o = "ninth";
        else if (last.equals("twelve")) o = "twelfth";
        else if (last.endsWith("y")) o = last.substring(0, last.length() - 1) + "ieth";
        else o = last + "th";
        return head + o;
    }

    public static String point(String lang) {
        if (Script.BEN.equals(lang)) return "দশমিক";
        if (Script.HIN.equals(lang)) return "दशमलव";
        return "point";
    }

    static String minus(String lang) {
        if (Script.BEN.equals(lang)) return "মাইনাস";
        if (Script.HIN.equals(lang)) return "माइनस";
        return "minus";
    }

    private static String indian(long n, String[] t, boolean bengali) {
        if (n < 100) return t[(int) n];
        StringBuilder sb = new StringBuilder();
        long crore = n / 10000000L;
        n %= 10000000L;
        if (crore > 0) sb.append(indian(crore, t, bengali)).append(' ').append(bengali ? "কোটি" : "करोड़");
        int lakh = (int) (n / 100000);
        n %= 100000;
        if (lakh > 0) sp(sb).append(t[lakh]).append(' ').append(bengali ? "লাখ" : "लाख");
        int thousand = (int) (n / 1000);
        n %= 1000;
        if (thousand > 0) sp(sb).append(t[thousand]).append(' ').append(bengali ? "হাজার" : "हज़ार");
        int hundred = (int) (n / 100);
        n %= 100;
        if (hundred > 0) {
            if (bengali) sp(sb).append(BN_HUNDREDS[hundred]);
            else sp(sb).append(t[hundred]).append(" सौ");
        }
        if (n > 0) sp(sb).append(t[(int) n]);
        return sb.toString();
    }

    private static String english(long n) {
        if (n < 20) return EN_ONES[(int) n];
        if (n < 100) return EN_TENS[(int) (n / 10)] + (n % 10 == 0 ? "" : " " + EN_ONES[(int) (n % 10)]);
        if (n < 1000) return EN_ONES[(int) (n / 100)] + " hundred" + (n % 100 == 0 ? "" : " " + english(n % 100));
        String[] scales = {"thousand", "million", "billion", "trillion"};
        long[] sizes = {1000L, 1000000L, 1000000000L, 1000000000000L};
        for (int i = sizes.length - 1; i >= 0; i--) {
            if (n >= sizes[i]) {
                return english(n / sizes[i]) + " " + scales[i] + (n % sizes[i] == 0 ? "" : " " + english(n % sizes[i]));
            }
        }
        return Long.toString(n);
    }

    private static StringBuilder sp(StringBuilder sb) {
        if (sb.length() > 0) sb.append(' ');
        return sb;
    }
}
