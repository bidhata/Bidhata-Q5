// SPDX-License-Identifier: Apache-2.0
// Host test of the Bidhata EQ core: measured gain of stepped sines against the analytic response
// (the player's SoundBand.responseDb, re-done here independently), and null tests.
// Run: effects/bidhataeq/test/run.sh
#include <math.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "../eq_core.h"

static int failures;
#define CHECK(cond, ...) do { if (!(cond)) { failures++; printf("FAIL: " __VA_ARGS__); printf("\n"); } } while (0)

// SoundBand.responseDb (Java), line for line
static double response_db(int type, double freq, double gain, double q, double f, double fs) {
    double nyq = fs * 0.5;
    double f0 = fmin(fmax(freq, 1.0), nyq * 0.99);
    double w0 = 2 * M_PI * f0 / fs;
    double cw = cos(w0), alpha = sin(w0) / (2 * q);
    double a = pow(10, gain / 40.0), sq = sqrt(a);
    double b0, b1, b2, a0, a1, a2;
    switch (type) {
    case 1:
        b0 = a * ((a + 1) - (a - 1) * cw + 2 * sq * alpha);
        b1 = 2 * a * ((a - 1) - (a + 1) * cw);
        b2 = a * ((a + 1) - (a - 1) * cw - 2 * sq * alpha);
        a0 = (a + 1) + (a - 1) * cw + 2 * sq * alpha;
        a1 = -2 * ((a - 1) + (a + 1) * cw);
        a2 = (a + 1) + (a - 1) * cw - 2 * sq * alpha;
        break;
    case 2:
        b0 = a * ((a + 1) + (a - 1) * cw + 2 * sq * alpha);
        b1 = -2 * a * ((a - 1) + (a + 1) * cw);
        b2 = a * ((a + 1) + (a - 1) * cw - 2 * sq * alpha);
        a0 = (a + 1) - (a - 1) * cw + 2 * sq * alpha;
        a1 = 2 * ((a - 1) - (a + 1) * cw);
        a2 = (a + 1) - (a - 1) * cw - 2 * sq * alpha;
        break;
    case 3: b0 = (1 - cw) / 2; b1 = 1 - cw; b2 = b0; a0 = 1 + alpha; a1 = -2 * cw; a2 = 1 - alpha; break;
    case 4: b0 = (1 + cw) / 2; b1 = -(1 + cw); b2 = b0; a0 = 1 + alpha; a1 = -2 * cw; a2 = 1 - alpha; break;
    case 5: b0 = alpha; b1 = 0; b2 = -alpha; a0 = 1 + alpha; a1 = -2 * cw; a2 = 1 - alpha; break;
    case 6: b0 = 1; b1 = -2 * cw; b2 = 1; a0 = 1 + alpha; a1 = -2 * cw; a2 = 1 - alpha; break;
    default:
        b0 = 1 + alpha * a; b1 = -2 * cw; b2 = 1 - alpha * a;
        a0 = 1 + alpha / a; a1 = -2 * cw; a2 = 1 - alpha / a;
    }
    double w = 2 * M_PI * fmin(f, nyq) / fs;
    double c1 = cos(w), s1 = sin(w), c2 = cos(2 * w), s2 = sin(2 * w);
    double nr = b0 + b1 * c1 + b2 * c2, ni = -(b1 * s1 + b2 * s2);
    double dr = a0 + a1 * c1 + a2 * c2, di = -(a1 * s1 + a2 * s2);
    double mag2 = (nr * nr + ni * ni) / fmax(dr * dr + di * di, 1e-30);
    return 10 * log10(fmax(mag2, 1e-12));
}

// the blob exactly as the launcher builds it (ByteBuffer, native order)
static uint32_t blob(uint8_t *out, int enabled, float preamp, int n, const int *t, const float *f,
                     const float *g, const float *q) {
    memcpy(out, &enabled, 4);
    memcpy(out + 4, &preamp, 4);
    memcpy(out + 8, &n, 4);
    for (int i = 0; i < n; i++) {
        memcpy(out + 12 + 16 * i, &t[i], 4);
        memcpy(out + 16 + 16 * i, &f[i], 4);
        memcpy(out + 20 + 16 * i, &g[i], 4);
        memcpy(out + 24 + 16 * i, &q[i], 4);
    }
    return BEQ_BLOB_SIZE(n);
}

static beq_t eq;
static uint8_t b[BEQ_BLOB_SIZE(BEQ_MAX_BANDS)];

static void load(int enabled, float preamp, int n, const int *t, const float *f, const float *g,
                 const float *q) {
    beq_curve_t c;
    uint32_t sz = blob(b, enabled, preamp, n, t, f, g, q);
    int r = beq_parse(b, sz, &c);
    CHECK(r == 0, "parse %d", r);
    beq_set_curve(&eq, &c);
}

// stereo sine through the effect in 2048-frame blocks (in place, as AudioFlinger does)
static double measure_db(double freq, uint32_t fs, double amp) {
    const size_t total = fs * 2, block = 2048;
    int16_t *buf = malloc(total * 2 * sizeof(int16_t));
    int16_t *ref = malloc(total * 2 * sizeof(int16_t));
    for (size_t i = 0; i < total; i++) {
        int16_t v = (int16_t)lrint(amp * sin(2 * M_PI * freq * (double)i / fs));
        buf[2 * i] = buf[2 * i + 1] = ref[2 * i] = ref[2 * i + 1] = v;
    }
    beq_reset(&eq);
    for (size_t at = 0; at < total; at += block) {
        size_t n = total - at < block ? total - at : block;
        beq_process_s16(&eq, buf + 2 * at, buf + 2 * at, n, 2, 0);
    }
    double so = 0, si = 0, diff = 0;
    for (size_t i = total / 2; i < total; i++) { // skip the first second: filters settle
        so += (double)buf[2 * i] * buf[2 * i];
        si += (double)ref[2 * i] * ref[2 * i];
        diff += fabs((double)buf[2 * i] - buf[2 * i + 1]);
    }
    CHECK(diff == 0, "left and right differ at %.0f Hz", freq);
    free(buf); free(ref);
    return 10 * log10(so / si);
}

static void response_test(uint32_t fs) {
    // three bands of a typical AutoEQ curve + the player's bass boost shelf
    int t[] = { 0, 2, 0, 1 };
    float f[] = { 1000, 8000, 120, 80 };
    float g[] = { 6, -4, -3, 6 };
    float q[] = { 1.41f, 0.707f, 0.8f, 0.707f };
    float pre = -6.5f;
    beq_set_rate(&eq, fs);
    load(1, pre, 4, t, f, g, q);
    const double probe[] = { 30, 60, 100, 250, 500, 1000, 2000, 4000, 8000, 12000, 16000 };
    double worst = 0;
    for (size_t k = 0; k < sizeof(probe) / sizeof(probe[0]); k++) {
        double want = pre;
        for (int i = 0; i < 4; i++) want += response_db(t[i], f[i], g[i], q[i], probe[k], fs);
        double got = measure_db(probe[k], fs, 3000);
        double err = fabs(got - want);
        if (err > worst) worst = err;
        printf("  %5u Hz  %6.0f Hz  want %+7.3f dB  got %+7.3f dB  err %.3f\n", fs, probe[k], want, got, err);
        CHECK(err <= 0.2, "%.0f Hz at %u Hz: %.3f dB off", probe[k], fs, err);
    }
    printf("  worst error at %u Hz: %.3f dB\n", fs, worst);
}

static void all_types_test(void) {
    // every filter type once, against the analytic curve
    beq_set_rate(&eq, 44100);
    for (int type = 0; type <= 6; type++) {
        int t[] = { type };
        float f[] = { 1500 }, g[] = { type <= 2 ? 5.f : 0.f }, q[] = { 0.9f };
        load(1, 0, 1, t, f, g, q);
        const double probe[] = { 200, 1000, 1500, 3000, 9000 };
        for (int k = 0; k < 5; k++) {
            double want = response_db(type, f[0], g[0], q[0], probe[k], 44100);
            if (want < -40) continue; // deep notch/band edges: below the int16 noise floor
            double got = measure_db(probe[k], 44100, 3000);
            CHECK(fabs(got - want) <= 0.2, "type %d at %.0f Hz: want %.3f got %.3f", type, probe[k], want, got);
        }
    }
}

static void null_tests(void) {
    const size_t n = 44100;
    int16_t *in = malloc(n * 2 * sizeof(int16_t)), *out = malloc(n * 2 * sizeof(int16_t));
    srand(1);
    for (size_t i = 0; i < n * 2; i++) in[i] = (int16_t)((rand() & 0xffff) - 32768);
    in[0] = 32767; in[1] = -32768; // full scale both ways

    // flat: enabled, preamp 0, only 0 dB peaking/shelf bands
    int t[] = { 0, 1, 2 };
    float f[] = { 100, 1000, 10000 }, g[] = { 0, 0, 0 }, q[] = { 1, 0.7f, 0.7f };
    beq_set_rate(&eq, 44100);
    load(1, 0, 3, t, f, g, q);
    CHECK(!eq.active, "flat curve should bypass");
    beq_process_s16(&eq, in, out, n, 2, 0);
    CHECK(memcmp(in, out, n * 4) == 0, "flat curve is not bit-identical");

    // switched off with a real curve inside
    float g2[] = { 9, -6, 4 };
    load(0, -3, 3, t, f, g2, q);
    CHECK(!eq.active, "disabled curve should bypass");
    beq_process_s16(&eq, in, out, n, 2, 0);
    CHECK(memcmp(in, out, n * 4) == 0, "disabled curve is not bit-identical");

    // the arithmetic path itself (int16 -> float -> int16, unity gain) is lossless
    load(1, 0, 0, t, f, g, q);
    eq.active = 1;
    beq_process_s16(&eq, in, out, n, 2, 0);
    CHECK(memcmp(in, out, n * 4) == 0, "unity float path is not bit-identical");
    eq.active = 0;

    // accumulate mode adds onto the output, saturating
    for (size_t i = 0; i < n * 2; i++) out[i] = 20000;
    beq_process_s16(&eq, in, out, n, 2, 1);
    int ok = 1;
    for (size_t i = 0; i < n * 2; i++) {
        int32_t want = 20000 + in[i];
        if (want > 32767) want = 32767;
        if (out[i] != want) ok = 0;
    }
    CHECK(ok, "accumulate bypass");

    // loud boost saturates instead of wrapping
    int tb[] = { 0 };
    float fb[] = { 1000 }, gb[] = { 20 }, qb[] = { 1 };
    load(1, 12, 1, tb, fb, gb, qb);
    for (size_t i = 0; i < n; i++) in[2 * i] = in[2 * i + 1] = (int16_t)lrint(30000 * sin(2 * M_PI * 1000 * i / 44100.0));
    beq_process_s16(&eq, in, out, n, 2, 0);
    int hi = 0, lo = 0;
    for (size_t i = 0; i < n * 2; i++) { if (out[i] == 32767) hi++; if (out[i] == -32768) lo++; }
    CHECK(hi > 0 && lo > 0, "no saturation seen");
    free(in); free(out);
}

static void parse_tests(void) {
    beq_curve_t c;
    int t[BEQ_MAX_BANDS + 1] = { 0 };
    float f[BEQ_MAX_BANDS + 1], g[BEQ_MAX_BANDS + 1], q[BEQ_MAX_BANDS + 1];
    for (int i = 0; i <= BEQ_MAX_BANDS; i++) { f[i] = 100.f + i * 500; g[i] = 1; q[i] = 1; }
    uint8_t big[BEQ_BLOB_SIZE(BEQ_MAX_BANDS + 1)];
    uint32_t sz = blob(big, 1, 0, BEQ_MAX_BANDS, t, f, g, q);
    CHECK(beq_parse(big, sz, &c) == 0 && c.n == BEQ_MAX_BANDS, "33 bands must parse");
    CHECK(beq_parse(big, sz - 1, &c) != 0, "short blob accepted");
    sz = blob(big, 1, 0, BEQ_MAX_BANDS + 1, t, f, g, q);
    CHECK(beq_parse(big, sz, &c) != 0, "34 bands accepted");
    float nan = NAN;
    sz = blob(big, 1, 0, 2, t, f, g, q);
    memcpy(big + 12 + 16 + 8, &nan, 4);
    CHECK(beq_parse(big, sz, &c) != 0, "NaN gain accepted");
    // round trip through GET_PARAM's writer
    sz = blob(big, 1, -2.5f, 3, t, f, g, q);
    CHECK(beq_parse(big, sz, &c) == 0, "parse 3");
    beq_set_curve(&eq, &c);
    uint8_t back[BEQ_BLOB_SIZE(BEQ_MAX_BANDS)];
    CHECK(beq_write(&eq, back, sizeof(back)) == sz && memcmp(back, big, sz) == 0, "write != parse");
    // all 33 filters running at 48 kHz stay finite on full-scale noise
    for (int i = 0; i < BEQ_MAX_BANDS; i++) { t[i] = i % 7; g[i] = (i % 2) ? 6.f : -6.f; q[i] = 0.1f + i * 0.5f; }
    beq_set_rate(&eq, 48000);
    sz = blob(big, 1, -12, BEQ_MAX_BANDS, t, f, g, q);
    CHECK(beq_parse(big, sz, &c) == 0, "parse 33");
    beq_set_curve(&eq, &c);
    CHECK(eq.nb == BEQ_MAX_BANDS, "33 filters expected, got %d", eq.nb);
    static float fb[48000 * 2];
    for (int i = 0; i < 48000 * 2; i++) fb[i] = (float)((rand() / (double)RAND_MAX) * 2 - 1);
    beq_process_f32(&eq, fb, fb, 48000, 2, 0);
    int fin = 1;
    for (int i = 0; i < 48000 * 2; i++) if (!isfinite(fb[i])) fin = 0;
    CHECK(fin, "33-filter chain blew up");
}

int main(void) {
    beq_init(&eq, 44100);
    printf("response, 3 bands + bass shelf, preamp -6.5 dB\n");
    response_test(44100);
    response_test(48000);
    all_types_test();
    null_tests();
    parse_tests();
    printf(failures ? "%d FAILED\n" : "all passed\n", failures);
    return failures != 0;
}
