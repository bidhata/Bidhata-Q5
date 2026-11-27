// SPDX-License-Identifier: LGPL-3.0-or-later
// Derived from edge-tts (https://github.com/rany2/edge-tts), src/edge_tts/drm.py, version 7.3.1,
// which is licensed under the GNU Lesser General Public License v3. This file stays under the
// LGPL-3.0; the rest of Bidhata Voice is Apache-2.0 (see tts/NOTICE.md).
package org.bidhata.voice.cloud;

/**
 * The Sec-MS-GEC value the Read Aloud service wants on every connection: a digest of the current
 * time (Windows file time, floored to 5 minutes) and the public client token. A Java translation
 * of edge-tts's drm.py ("v2" token, edge-tts 7.3.1, LGPL-3.0): same constants and steps, written
 * as plain 32-bit int arithmetic so it runs the same on the host and on Android.
 */
public final class EdgeToken {
    private EdgeToken() { }

    public static final String CLIENT_TOKEN = "6A5AA1D4EAFF4E9FB37E23D68491D6F4";
    private static final long WIN_EPOCH = 11644473600L;

    /** Seconds to add to the local clock (learnt from the server's Date header after a 403). */
    private static volatile long sSkew;

    public static void adjustSkew(long serverUnixSec) {
        sSkew = serverUnixSec - System.currentTimeMillis() / 1000;
    }

    public static long now() { return System.currentTimeMillis() / 1000 + sSkew; }

    public static String current() { return forTime(now()); }

    public static String forTime(long unixSec) {
        long s = unixSec + WIN_EPOCH;
        s -= s % 300;
        String in = (s * 10000000L) + CLIENT_TOKEN;
        byte[] data;
        try { data = in.getBytes("US-ASCII"); } catch (java.io.UnsupportedEncodingException e) { throw new RuntimeException(e); }
        byte[] sha = sha(data);
        int[] cs = cs64(data, sha);
        byte[] csb = new byte[8];
        putLe(csb, 0, cs[0]);
        putLe(csb, 4, cs[1]);
        return hex(csb) + "-" + hex(sha);
    }

    // --- the salted SHA-256 --------------------------------------------------------------------

    private static final int[] INIT = {0x6A09E667, 0xBB67AE85, 0x3C6EF372, 0xA54FF53A,
            0x510E527F, 0x9B05688C, 0x1F83D9AB, 0x5BE0CD19};
    private static final int[] STATE = {0xFD9FBEA2, 0x91243CE7, 0xBE499094, 0xCD2E1E0A,
            0x6C006F49, 0x04BD35AB, 0xFEB0A7E4, 0x03EFFBD2};
    private static final int[] SCHEDULE = {0xEB24BF9E, 0x1558691F, 0xA0C09EE2, 0x0CFA32BA,
            0xA622EE8C, 0xD1DD9491, 0xC0DD25A0, 0xF9E70AB6, 0xF0C31573, 0x7058CE4E,
            0x7188E606, 0x00E5AB33, 0xD258B060, 0x72766564};
    private static final int[] K = {
            0x428A2F98, 0x71374491, 0xB5C0FBCF, 0xE9B5DBA5, 0x3956C25B, 0x59F111F1, 0x923F82A4, 0xAB1C5ED5,
            0xD807AA98, 0x12835B01, 0x243185BE, 0x550C7DC3, 0x72BE5D74, 0x80DEB1FE, 0x9BDC06A7, 0xC19BF174,
            0xE49B69C1, 0xEFBE4786, 0x0FC19DC6, 0x240CA1CC, 0x2DE92C6F, 0x4A7484AA, 0x5CB0A9DC, 0x76F988DA,
            0x983E5152, 0xA831C66D, 0xB00327C8, 0xBF597FC7, 0xC6E00BF3, 0xD5A79147, 0x06CA6351, 0x14292967,
            0x27B70A85, 0x2E1B2138, 0x4D2C6DFC, 0x53380D13, 0x650A7354, 0x766A0ABB, 0x81C2C92E, 0x92722C85,
            0xA2BFE8A1, 0xA81A664B, 0xC24B8B70, 0xC76C51A3, 0xD192E819, 0xD6990624, 0xF40E3585, 0x106AA070,
            0x19A4C116, 0x1E376C08, 0x2748774C, 0x34B0BCB5, 0x391C0CB3, 0x4ED8AA4A, 0x5B9CCA4F, 0x682E6FF3,
            0x748F82EE, 0x78A5636F, 0x84C87814, 0x8CC70208, 0x90BEFFFA, 0xA4506CEB, 0xBEF9A3F7, 0xC67178F2};
    private static final int ADJ = 0xC9DC06A7;
    private static final int SIGMA0_ADJ = 0x059C0B80, SIGMA1_ADJ = 0x000B92C0;

    private static int s0(int v) { return Integer.rotateRight(v, 7) ^ Integer.rotateRight(v, 18) ^ (v >>> 3); }
    private static int s1(int v) { return Integer.rotateRight(v, 17) ^ Integer.rotateRight(v, 19) ^ (v >>> 10); }

    private static void expand(int[] w, int from) {
        for (int i = from; i < 64; i++) w[i] = s1(w[i - 2]) + w[i - 7] + s0(w[i - 15]) + w[i - 16];
    }

    private static int[] rounds(int[] st, int[] w, int first) {
        int a = st[0], b = st[1], c = st[2], d = st[3], e = st[4], f = st[5], g = st[6], h = st[7];
        for (int i = first; i < 64; i++) {
            int k = (first == 14 && i == 14) ? ADJ : K[i];
            int t1 = h + (Integer.rotateRight(e, 6) ^ Integer.rotateRight(e, 11) ^ Integer.rotateRight(e, 25))
                    + (g ^ (e & (f ^ g))) + k + w[i];
            int t2 = (Integer.rotateRight(a, 2) ^ Integer.rotateRight(a, 13) ^ Integer.rotateRight(a, 22))
                    + ((a & b) | (c & (a | b)));
            h = g; g = f; f = e; e = d + t1; d = c; c = b; b = a; a = t1 + t2;
        }
        return new int[] {a, b, c, d, e, f, g, h};
    }

    /** The state after the secret prefix and the first seven bytes of data. */
    private static int[] init(byte[] d) {
        int[] w = new int[64];
        w[14] = ((d[0] & 0xFF) << 16) | ((d[1] & 0xFF) << 8) | (d[2] & 0xFF);
        w[15] = ((d[3] & 0xFF) << 24) | ((d[4] & 0xFF) << 16) | ((d[5] & 0xFF) << 8) | (d[6] & 0xFF);
        for (int i = 16; i < 30; i++) {
            int v = SCHEDULE[i - 16];
            if (i - 2 >= 14) v += i == 16 ? (s1(w[i - 2]) ^ SIGMA1_ADJ) : s1(w[i - 2]);
            if (i - 7 >= 14) v += w[i - 7];
            if (i - 15 >= 14) v += i == 29 ? (s0(w[i - 15]) ^ SIGMA0_ADJ) : s0(w[i - 15]);
            w[i] = v;
        }
        w[30] = s1(w[28]) + w[23] + s0(w[15]) + w[14] + ADJ - K[14];
        expand(w, 31);
        int[] r = rounds(STATE, w, 14);
        int[] out = new int[8];
        for (int i = 0; i < 8; i++) out[i] = INIT[i] + r[i];
        return out;
    }

    static byte[] sha(byte[] data) {
        int length = 57 + data.length;
        int pad = ((55 - length) % 64 + 64) % 64;   // no Math.floorMod before API 24
        byte[] p = new byte[data.length - 7 + 1 + pad + 8];
        System.arraycopy(data, 7, p, 0, data.length - 7);
        p[data.length - 7] = (byte) 0x80;
        long bits = length * 8L;
        for (int i = 0; i < 8; i++) p[p.length - 1 - i] = (byte) (bits >>> (8 * i));
        int[] st = init(data);
        int[] w = new int[64];
        for (int off = 0; off < p.length; off += 64) {
            for (int i = 0; i < 16; i++) {
                int o = off + 4 * i;
                w[i] = ((p[o] & 0xFF) << 24) | ((p[o + 1] & 0xFF) << 16) | ((p[o + 2] & 0xFF) << 8) | (p[o + 3] & 0xFF);
            }
            expand(w, 16);
            int[] r = rounds(st, w, 0);
            for (int i = 0; i < 8; i++) st[i] += r[i];
        }
        byte[] out = new byte[32];
        for (int i = 0; i < 8; i++) {
            out[4 * i] = (byte) (st[i] >>> 24);
            out[4 * i + 1] = (byte) (st[i] >>> 16);
            out[4 * i + 2] = (byte) (st[i] >>> 8);
            out[4 * i + 3] = (byte) st[i];
        }
        return out;
    }

    // --- the CS64 checksum ---------------------------------------------------------------------

    private static final int[][] CS = {
            {0xE82E91B1, 0xB32700D0}, {0x44DE24C6, 0x88DFF51D}, {0x3BEB65BC, 0x29514038},
            {0xC89C5933, 0xB328CBDF}, {0x8D1EC211, 0xD405B4D5}, {0x314EF5D5, 0x26E55F3C},
            {0xE92491B1, 0x607801C6}, {0xF0A5B9D5, 0x82B2C1FB}, {0x06064CF3, 0xFA51A3DA},
            {0xDA79FA60, 0x207CC464}, {0xBED20560, 0x3C3C74F3}, {0x89F9C9F8, 0xD2D14B61},
            {0x35FA38C6, 0xBB04A2C1}, {0xCB49E3C6, 0xC5626167}};
    private static final int CS_FACTOR = 0x82893933, CS_ADJ0 = 0xF2F90B1A, CS_ADJ1 = 0x0B1A0000;

    private static int rol16(int v) { return Integer.rotateLeft(v, 16); }

    private static int[] cs64(byte[] data, byte[] digest) {
        int keyA = getLe(digest, 0) | 1, keyB = getLe(digest, 4) | 1;
        int[] factors = {keyA * CS_FACTOR, keyB * CS_FACTOR};
        // the words of 0x00 + data, little-endian, zero-padded to an even count
        int len = data.length + 1;
        int nw = (len + 3) / 4;
        if (nw % 2 != 0) nw++;
        byte[] buf = new byte[nw * 4];
        System.arraycopy(data, 0, buf, 1, data.length);
        int n = CS.length + nw;
        int[] terms = new int[n], offsets = new int[n];
        for (int i = 0; i < CS.length; i++) {
            terms[i] = CS[i][0] * factors[i % 2];
            offsets[i] = CS[i][1];
        }
        for (int i = 0; i < nw; i++) {
            int word = getLe(buf, 4 * i);
            boolean even = i % 2 == 0;
            int term = word * (even ? keyA : keyB);
            int offset = rol16(word) * (even ? 0xEF0569FB : 0xC31713DB);
            if (i == 0) { term += CS_ADJ0 * factors[0]; offset += CS_ADJ1; }
            terms[CS.length + i] = term;
            offsets[CS.length + i] = offset;
        }
        int swapAcc = 0, swapLast = 0, state = 0, acc = 0;
        for (int i = 0; i < n; i += 2) {
            int x = terms[i], y = terms[i + 1];
            int t = rol16(offsets[i] + x);
            int q = t * 0x76F50F34;
            swapAcc += rol16(q) * 0xC3EFEA97 + q;
            t = rol16(offsets[i + 1] + y);
            q = t * 0x1881CE3C;
            swapLast = rol16(q) * 0x35BD1EC9 + q;
            swapAcc += swapLast;

            state = state * keyA + x;
            state = rol16(state) * 0xCF98B111;
            state = rol16(state) * 0x87085B9F;
            state = rol16(state) * 0x12CEB96D;
            state = rol16(state) * 0x257E1D83;
            acc += state;
            t = state * keyB + y;
            t = rol16(t) * 0xA27416F5;
            t = rol16(t) * 0xD38396FF;
            state = rol16(rol16(t) * 0x7C932B89) * 0xBFA49F69;
            acc += state;
        }
        return new int[] {swapLast ^ state, swapAcc ^ acc};
    }

    private static int getLe(byte[] b, int o) {
        return (b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8) | ((b[o + 2] & 0xFF) << 16) | ((b[o + 3] & 0xFF) << 24);
    }

    private static void putLe(byte[] b, int o, int v) {
        b[o] = (byte) v; b[o + 1] = (byte) (v >>> 8); b[o + 2] = (byte) (v >>> 16); b[o + 3] = (byte) (v >>> 24);
    }

    private static final char[] HEX = "0123456789ABCDEF".toCharArray();

    static String hex(byte[] b) {
        char[] c = new char[b.length * 2];
        for (int i = 0; i < b.length; i++) { c[2 * i] = HEX[(b[i] >> 4) & 15]; c[2 * i + 1] = HEX[b[i] & 15]; }
        return new String(c);
    }
}
