package org.bidhata.player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * AutoEq's "ParametricEQ.txt" (the Equalizer APO format):
 *   Preamp: -6.2 dB
 *   Filter 1: ON PK Fc 105 Hz Gain -2.3 dB Q 0.70
 * No Android classes here, so it runs under plain java for testing.
 */
final class SoundEqText {
    private SoundEqText() { }

    static final class Result {
        float preamp;
        final List<SoundBand> bands = new ArrayList<>();
        /** filters left out: switched off, unknown type or over the band limit */
        int skipped;
    }

    private static final String NUM = "([-+]?\\d+(?:[.,]\\d+)?)";
    private static final Pattern PREAMP = Pattern.compile("(?i)^\\s*preamp\\s*:\\s*" + NUM + "\\s*db");
    private static final Pattern FILTER = Pattern.compile(
            "(?i)^\\s*filter\\s*\\d*\\s*:\\s*(on|off)\\s+([a-z]+)\\s+fc\\s+" + NUM + "\\s*hz"
            + "(?:\\s+gain\\s+" + NUM + "\\s*db)?(?:\\s+q\\s+" + NUM + ")?");

    /** null when the text has no filters at all */
    static Result parse(String text, int maxBands) {
        if (text == null) return null;
        if (text.startsWith("﻿")) text = text.substring(1);
        Result r = new Result();
        boolean any = false;
        for (String line : text.split("\\r?\\n|\\r")) {
            Matcher m = PREAMP.matcher(line);
            if (m.find()) { r.preamp = num(m.group(1), 0f); any = true; continue; }
            m = FILTER.matcher(line);
            if (!m.find()) continue;
            any = true;
            int type = type(m.group(2));
            if (!"on".equalsIgnoreCase(m.group(1)) || type < 0 || r.bands.size() >= maxBands) {
                r.skipped++;
                continue;
            }
            // shelves without an explicit Q are the classic 12 dB/oct slope
            float q = num(m.group(5), type == SoundBand.LOW_SHELF || type == SoundBand.HIGH_SHELF ? 0.707f : 1.41f);
            r.bands.add(new SoundBand(type, num(m.group(3), 1000f), num(m.group(4), 0f), q));
        }
        if (!any) return null;
        if (r.preamp > 24f) r.preamp = 24f;
        if (r.preamp < -24f) r.preamp = -24f;
        return r;
    }

    static int type(String code) {
        switch (code.toUpperCase(Locale.ROOT)) {
            case "PK": case "PEQ": case "PEAK": return SoundBand.PEAKING;
            case "LS": case "LSC": case "LSQ": return SoundBand.LOW_SHELF;
            case "HS": case "HSC": case "HSQ": return SoundBand.HIGH_SHELF;
            case "LP": case "LPQ": return SoundBand.LOW_PASS;
            case "HP": case "HPQ": return SoundBand.HIGH_PASS;
            case "BP": return SoundBand.BAND_PASS;
            case "NO": return SoundBand.NOTCH;
            default: return -1;
        }
    }

    private static float num(String s, float def) {
        if (s == null) return def;
        try {
            return Float.parseFloat(s.replace(',', '.'));
        } catch (NumberFormatException e) {
            return def;
        }
    }

    /** The same format back, for sharing with other players. */
    static String format(float preamp, List<SoundBand> bands) {
        StringBuilder sb = new StringBuilder();
        sb.append(String.format(Locale.ROOT, "Preamp: %.1f dB%n", preamp));
        int i = 1;
        for (SoundBand b : bands) {
            String code = b.type == SoundBand.LOW_SHELF ? "LSC" : b.type == SoundBand.HIGH_SHELF ? "HSC" : SoundBand.SHORT[b.type];
            sb.append(String.format(Locale.ROOT, "Filter %d: %s %s Fc %.0f Hz Gain %.1f dB Q %.2f%n",
                    i++, b.on ? "ON" : "OFF", code, b.freq, b.gain, b.q));
        }
        return sb.toString();
    }
}
