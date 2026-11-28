// SPDX-License-Identifier: Apache-2.0
// Bidhata EQ filter core: a cascade of RBJ cookbook biquads (Direct Form I, float), the same
// filters and order of operations as the player's engine (Flick, rust/src/audio/equalizer.rs),
// so the system EQ sounds like the player's own did.
#include "eq_core.h"

#include <errno.h>
#include <math.h>
#include <string.h>

#if defined(__ARM_NEON__) || defined(__ARM_NEON)
#include <arm_neon.h>
#define BEQ_NEON 1
#endif

static float clampf(float v, float lo, float hi) { return v < lo ? lo : v > hi ? hi : v; }

beq_coef_t beq_coef(const beq_band_t *band, double fs) {
    double nyq = fs * 0.5;
    double f0 = band->freq;
    if (f0 < 1.0) f0 = 1.0;
    if (f0 > nyq * 0.99) f0 = nyq * 0.99;
    double q = band->q < 0.1f ? 0.1 : band->q > 20.f ? 20.0 : band->q;
    double w0 = 2.0 * M_PI * f0 / fs;
    double cw = cos(w0), alpha = sin(w0) / (2.0 * q);
    double a = pow(10.0, band->gain / 40.0), sq = sqrt(a);
    double b0, b1, b2, a0, a1, a2;
    switch (band->type) {
    case BEQ_LOW_SHELF:
        b0 = a * ((a + 1) - (a - 1) * cw + 2 * sq * alpha);
        b1 = 2 * a * ((a - 1) - (a + 1) * cw);
        b2 = a * ((a + 1) - (a - 1) * cw - 2 * sq * alpha);
        a0 = (a + 1) + (a - 1) * cw + 2 * sq * alpha;
        a1 = -2 * ((a - 1) + (a + 1) * cw);
        a2 = (a + 1) + (a - 1) * cw - 2 * sq * alpha;
        break;
    case BEQ_HIGH_SHELF:
        b0 = a * ((a + 1) + (a - 1) * cw + 2 * sq * alpha);
        b1 = -2 * a * ((a - 1) + (a + 1) * cw);
        b2 = a * ((a + 1) + (a - 1) * cw - 2 * sq * alpha);
        a0 = (a + 1) - (a - 1) * cw + 2 * sq * alpha;
        a1 = 2 * ((a - 1) - (a + 1) * cw);
        a2 = (a + 1) - (a - 1) * cw - 2 * sq * alpha;
        break;
    case BEQ_LOW_PASS:
        b0 = (1 - cw) / 2; b1 = 1 - cw; b2 = b0; a0 = 1 + alpha; a1 = -2 * cw; a2 = 1 - alpha;
        break;
    case BEQ_HIGH_PASS:
        b0 = (1 + cw) / 2; b1 = -(1 + cw); b2 = b0; a0 = 1 + alpha; a1 = -2 * cw; a2 = 1 - alpha;
        break;
    case BEQ_BAND_PASS:
        b0 = alpha; b1 = 0; b2 = -alpha; a0 = 1 + alpha; a1 = -2 * cw; a2 = 1 - alpha;
        break;
    case BEQ_NOTCH:
        b0 = 1; b1 = -2 * cw; b2 = 1; a0 = 1 + alpha; a1 = -2 * cw; a2 = 1 - alpha;
        break;
    default: // peaking
        b0 = 1 + alpha * a; b1 = -2 * cw; b2 = 1 - alpha * a;
        a0 = 1 + alpha / a; a1 = -2 * cw; a2 = 1 - alpha / a;
        break;
    }
    beq_coef_t c = { (float)(b0 / a0), (float)(b1 / a0), (float)(b2 / a0),
                     (float)(a1 / a0), (float)(a2 / a0) };
    return c;
}

// a peaking or shelf filter at 0 dB is a no-op; running it would only add rounding
static int is_identity(const beq_band_t *b) { return b->type <= BEQ_HIGH_SHELF && b->gain == 0.f; }

static void recompute(beq_t *e) {
    const beq_curve_t *c = &e->curve;
    int nb = 0;
    if (c->enabled) {
        for (int i = 0; i < c->n; i++) {
            if (is_identity(&c->band[i])) continue;
            e->c[nb++] = beq_coef(&c->band[i], (double)e->rate);
        }
    }
    e->nb = nb;
    e->preamp = c->enabled ? powf(10.f, c->preamp_db / 20.f) : 1.f;
    e->active = c->enabled && (nb > 0 || c->preamp_db != 0.f);
}

void beq_reset(beq_t *e) { memset(e->st, 0, sizeof(e->st)); }

void beq_init(beq_t *e, uint32_t rate) {
    memset(e, 0, sizeof(*e));
    e->rate = rate ? rate : 44100;
    recompute(e);
}

void beq_set_rate(beq_t *e, uint32_t rate) {
    if (rate == 0) return;
    e->rate = rate;
    recompute(e);
    beq_reset(e);
}

void beq_set_curve(beq_t *e, const beq_curve_t *c) {
    int was = e->active, old_nb = e->nb;
    e->curve = *c;
    recompute(e);
    // a filter slot that starts running again must not replay stale history
    if (!was || e->nb != old_nb) {
        for (int i = old_nb < e->nb ? old_nb : e->nb; i < BEQ_MAX_BANDS; i++)
            memset(e->st[i], 0, sizeof(e->st[i]));
        if (!was) beq_reset(e);
    }
}

static int32_t rd_i32(const uint8_t *p) { int32_t v; memcpy(&v, p, 4); return v; }
static float rd_f32(const uint8_t *p) { float v; memcpy(&v, p, 4); return v; }

int beq_parse(const void *blob, uint32_t size, beq_curve_t *out) {
    const uint8_t *p = (const uint8_t *)blob;
    if (blob == NULL || size < BEQ_BLOB_SIZE(0)) return -EINVAL;
    int32_t n = rd_i32(p + 8);
    if (n < 0 || n > BEQ_MAX_BANDS || size != (uint32_t)BEQ_BLOB_SIZE(n)) return -EINVAL;
    beq_curve_t c;
    memset(&c, 0, sizeof(c));
    c.enabled = rd_i32(p) != 0;
    c.preamp_db = rd_f32(p + 4);
    if (!isfinite(c.preamp_db)) return -EINVAL;
    c.preamp_db = clampf(c.preamp_db, -30.f, 30.f);
    c.n = n;
    for (int i = 0; i < n; i++) {
        const uint8_t *b = p + 12 + 16 * i;
        beq_band_t *d = &c.band[i];
        d->type = rd_i32(b);
        d->freq = rd_f32(b + 4);
        d->gain = rd_f32(b + 8);
        d->q = rd_f32(b + 12);
        if (!isfinite(d->freq) || !isfinite(d->gain) || !isfinite(d->q)) return -EINVAL;
        if (d->type < BEQ_PEAKING || d->type > BEQ_NOTCH) d->type = BEQ_PEAKING;
        d->freq = clampf(d->freq, 1.f, 96000.f);
        d->gain = clampf(d->gain, -30.f, 30.f);
        d->q = clampf(d->q, 0.1f, 20.f);
    }
    *out = c;
    return 0;
}

uint32_t beq_write(const beq_t *e, void *blob, uint32_t room) {
    const beq_curve_t *c = &e->curve;
    uint32_t size = BEQ_BLOB_SIZE(c->n);
    if (room < size) return 0;
    uint8_t *p = (uint8_t *)blob;
    memcpy(p, &c->enabled, 4);
    memcpy(p + 4, &c->preamp_db, 4);
    memcpy(p + 8, &c->n, 4);
    for (int i = 0; i < c->n; i++) memcpy(p + 12 + 16 * i, &c->band[i], 16);
    return size;
}

// One filter over n interleaved frames in buf, in place. Band-outer, frame-inner: the
// coefficients and history stay in registers for the whole chunk. The a1*y1 term comes last, so
// only one multiply-accumulate waits for the previous output (the A7 runs in order).
// Same terms as Flick's b0*x + b1*x1 + b2*x2 - a1*y1 - a2*y2; only the last two swap places.
static void run_filter(const beq_coef_t *c, float s[4][2], float *buf, size_t n, int channels) {
#ifdef BEQ_NEON
    if (channels == 2) {
        float32x2_t x1 = vld1_f32(s[0]), x2 = vld1_f32(s[1]);
        float32x2_t y1 = vld1_f32(s[2]), y2 = vld1_f32(s[3]);
        // in NEON registers once, not moved over from ARM registers every frame
        const float32x2_t b0 = vdup_n_f32(c->b0), b1 = vdup_n_f32(c->b1), b2 = vdup_n_f32(c->b2);
        const float32x2_t a1 = vdup_n_f32(c->a1), a2 = vdup_n_f32(c->a2);
        for (size_t i = 0; i < n; i++) {
            float32x2_t x = vld1_f32(buf + 2 * i);
            float32x2_t y = vmul_f32(x, b0);
            y = vmla_f32(y, x1, b1);
            y = vmla_f32(y, x2, b2);
            y = vmls_f32(y, y2, a2);
            y = vmls_f32(y, y1, a1);
            x2 = x1; x1 = x; y2 = y1; y1 = y;
            vst1_f32(buf + 2 * i, y);
        }
        vst1_f32(s[0], x1); vst1_f32(s[1], x2); vst1_f32(s[2], y1); vst1_f32(s[3], y2);
        return;
    }
#endif
    const float b0 = c->b0, b1 = c->b1, b2 = c->b2, a1 = c->a1, a2 = c->a2;
    for (int ch = 0; ch < channels; ch++) {
        float x1 = s[0][ch], x2 = s[1][ch], y1 = s[2][ch], y2 = s[3][ch];
        float *p = buf + ch;
        for (size_t i = 0; i < n; i++, p += channels) {
            float x = *p;
            float y = b0 * x + b1 * x1 + b2 * x2 - a2 * y2 - a1 * y1;
            x2 = x1; x1 = x; y2 = y1; y1 = y;
            *p = y;
        }
        s[0][ch] = x1; s[1][ch] = x2; s[2][ch] = y1; s[3][ch] = y2;
    }
}

static void run_chain(beq_t *e, size_t n, int channels) {
    for (int b = 0; b < e->nb; b++) run_filter(&e->c[b], e->st[b], e->buf, n, channels);
}

static inline int16_t to_s16(float v) {
    if (v >= 32767.f) return 32767;
    if (v <= -32768.f) return -32768;
    return (int16_t)(v >= 0.f ? (int32_t)(v + 0.5f) : -(int32_t)(-v + 0.5f));
}

static inline int16_t sat16(int32_t v) { return v > 32767 ? 32767 : v < -32768 ? -32768 : (int16_t)v; }

void beq_process_s16(beq_t *e, const int16_t *in, int16_t *out, size_t frames, int channels,
                     int accumulate) {
    if (channels < 1 || channels > 2) channels = 2;
    size_t total = frames * (size_t)channels;
    if (!e->active) {
        if (accumulate) {
            for (size_t i = 0; i < total; i++) out[i] = sat16((int32_t)out[i] + in[i]);
        } else if (in != out) {
            memmove(out, in, total * sizeof(int16_t));
        }
        return;
    }
    const float scale = e->preamp * (1.f / 32768.f);
    while (frames > 0) {
        size_t n = frames < BEQ_CHUNK ? frames : BEQ_CHUNK;
        size_t m = n * (size_t)channels;
        for (size_t i = 0; i < m; i++) e->buf[i] = (float)in[i] * scale;
        run_chain(e, n, channels);
        if (accumulate) {
            for (size_t i = 0; i < m; i++) out[i] = sat16((int32_t)out[i] + to_s16(e->buf[i] * 32768.f));
        } else {
            for (size_t i = 0; i < m; i++) out[i] = to_s16(e->buf[i] * 32768.f);
        }
        in += m; out += m; frames -= n;
    }
}

void beq_process_f32(beq_t *e, const float *in, float *out, size_t frames, int channels,
                     int accumulate) {
    if (channels < 1 || channels > 2) channels = 2;
    size_t total = frames * (size_t)channels;
    if (!e->active) {
        if (accumulate) {
            for (size_t i = 0; i < total; i++) out[i] += in[i];
        } else if (in != out) {
            memmove(out, in, total * sizeof(float));
        }
        return;
    }
    while (frames > 0) {
        size_t n = frames < BEQ_CHUNK ? frames : BEQ_CHUNK;
        size_t m = n * (size_t)channels;
        for (size_t i = 0; i < m; i++) e->buf[i] = in[i] * e->preamp;
        run_chain(e, n, channels);
        if (accumulate) {
            for (size_t i = 0; i < m; i++) out[i] += e->buf[i];
        } else {
            memcpy(out, e->buf, m * sizeof(float));
        }
        in += m; out += m; frames -= n;
    }
}
