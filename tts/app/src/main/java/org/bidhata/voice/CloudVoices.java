package org.bidhata.voice;

import org.bidhata.voice.text.Script;

/** The online voices offered per language; the first of each is the default. */
final class CloudVoices {
    private CloudVoices() { }

    static final String[] BEN = {"bn-IN-TanishaaNeural", "bn-IN-BashkarNeural", "bn-BD-NabanitaNeural", "bn-BD-PradeepNeural"};
    static final String[] HIN = {"hi-IN-SwaraNeural", "hi-IN-MadhurNeural"};
    static final String[] ENG = {"en-IN-NeerjaNeural", "en-US-AriaNeural"};

    static String[] of(String lang) {
        if (Script.BEN.equals(lang)) return BEN;
        if (Script.HIN.equals(lang)) return HIN;
        return ENG;
    }

    static boolean known(String name) { return langOf(name) != null; }

    /** Script.BEN/HIN/ENG for one of our voice names, else null. */
    static String langOf(String name) {
        if (name == null) return null;
        for (String l : new String[] {Script.BEN, Script.HIN, Script.ENG}) {
            for (String v : of(l)) if (v.equals(name)) return l;
        }
        return null;
    }

    /** "Tanishaa · India, female". */
    static String label(String name) {
        int b = name.indexOf('-', name.indexOf('-') + 1);
        String who = name.substring(b + 1).replace("Neural", "");
        String region = name.substring(name.indexOf('-') + 1, b);
        String where = "IN".equals(region) ? "India" : "BD".equals(region) ? "Bangladesh" : "US".equals(region) ? "US" : region;
        boolean male = who.equals("Bashkar") || who.equals("Pradeep") || who.equals("Madhur");
        return who + " · " + where + ", " + (male ? "male" : "female");
    }

    static java.util.Locale locale(String name) {
        String[] p = name.split("-");
        return new java.util.Locale(p[0], p[1]);
    }
}
