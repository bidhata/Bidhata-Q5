// SPDX-License-Identifier: Apache-2.0
// Bidhata EQ: the filter part, free of Android headers so it also builds on a PC for the tests.
#ifndef BIDHATA_EQ_CORE_H
#define BIDHATA_EQ_CORE_H

#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

// 31 parametric bands + the bass shelf + one spare
#define BEQ_MAX_BANDS 33
// frames per inner pass (the scratch buffer is this x 2 channels)
#define BEQ_CHUNK 256

// band types, the player's numbering (SoundBand / Engine.setEqualizer)
enum { BEQ_PEAKING, BEQ_LOW_SHELF, BEQ_HIGH_SHELF, BEQ_LOW_PASS, BEQ_HIGH_PASS,
       BEQ_BAND_PASS, BEQ_NOTCH };

typedef struct {
    int32_t type;
    float freq, gain, q;
} beq_band_t;

// what the launcher sends: the whole curve at once
typedef struct {
    int32_t enabled;
    float preamp_db;
    int32_t n;
    beq_band_t band[BEQ_MAX_BANDS];
} beq_curve_t;

typedef struct {
    float b0, b1, b2, a1, a2; // a0 normalised to 1
} beq_coef_t;

typedef struct {
    beq_curve_t curve;   // kept so a new sample rate can recompute the filters
    uint32_t rate;
    int active;          // 0: output = input, bit for bit
    float preamp;        // linear
    int nb;              // filters that run (0 dB peaking/shelves are left out)
    beq_coef_t c[BEQ_MAX_BANDS];
    float st[BEQ_MAX_BANDS][4][2]; // per filter: x1 x2 y1 y2, each {left, right}
    float buf[BEQ_CHUNK * 2];
} beq_t;

// Size of a curve blob for n bands: int enabled, float preamp dB, int n, n x {int type,
// float freq, float gain, float q}, native byte order.
#define BEQ_BLOB_SIZE(n) (12 + 16 * (n))

void beq_init(beq_t *e, uint32_t rate);
// 0, or -EINVAL for a malformed blob (then nothing changes)
int beq_parse(const void *blob, uint32_t size, beq_curve_t *out);
// writes the blob for the current curve; returns its size
uint32_t beq_write(const beq_t *e, void *blob, uint32_t room);
// new curve: filters recomputed, their history kept (no click while dragging a slider)
void beq_set_curve(beq_t *e, const beq_curve_t *c);
// new sample rate: filters recomputed and history cleared
void beq_set_rate(beq_t *e, uint32_t rate);
void beq_reset(beq_t *e);

// interleaved, channels 1 or 2, in may equal out; accumulate adds to out (saturating)
void beq_process_s16(beq_t *e, const int16_t *in, int16_t *out, size_t frames, int channels,
                     int accumulate);
void beq_process_f32(beq_t *e, const float *in, float *out, size_t frames, int channels,
                     int accumulate);

// RBJ cookbook coefficients, exactly what process() runs
beq_coef_t beq_coef(const beq_band_t *b, double fs);

#ifdef __cplusplus
}
#endif
#endif
