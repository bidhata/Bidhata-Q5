// SPDX-License-Identifier: Apache-2.0
// Bidhata EQ: a system-wide equalizer (AutoEQ curve + bass shelf). The launcher attaches it to
// the output mix (session 0) and sends the curve the listener set in Bidhata Player, so every
// app is equalised the same way. Structure follows AOSP's downmix and visualizer effects.
#define LOG_TAG "BidhataEq"

#include <errno.h>
#include <stdbool.h>
#include <stdlib.h>
#include <string.h>

#include <cutils/log.h>
#include <hardware/audio_effect.h>

#include "eq_core.h"

// Parameter keys (int32 in effect_param_t.data)
#define BEQ_PARAM_CURVE 1  // set/get: the curve blob, see eq_core.h
#define BEQ_PARAM_STATE 2  // get: int32 {active, filters running, sample rate}

// type 59c87e39-04f4-4e26-9a84-9f6f2ff5f378, implementation 28656730-723c-4ac6-b76d-d320de93718c
static const effect_descriptor_t gDescriptor = {
    { 0x59c87e39, 0x04f4, 0x4e26, 0x9a84, { 0x9f, 0x6f, 0x2f, 0xf5, 0xf3, 0x78 } },
    { 0x28656730, 0x723c, 0x4ac6, 0xb76d, { 0xd3, 0x20, 0xde, 0x93, 0x71, 0x8c } },
    EFFECT_CONTROL_API_VERSION,
    EFFECT_FLAG_TYPE_INSERT | EFFECT_FLAG_INSERT_FIRST,
    300, // cpu, 0.1 MIPS units: estimate for all 33 filters at 44.1 kHz stereo (NEON)
    sizeof(beq_t) / 1024,
    "Bidhata EQ",
    "Bidhata-Q5",
};

enum { ST_UNINIT, ST_READY, ST_ACTIVE };

typedef struct {
    const struct effect_interface_s *itfe; // must be first
    effect_config_t config;
    int state;
    beq_t eq;
} BeqContext;

static const struct effect_interface_s gInterface;

static bool same_uuid(const effect_uuid_t *a, const effect_uuid_t *b) {
    return memcmp(a, b, sizeof(*a)) == 0;
}

static int channels_of(uint32_t mask) { return mask == AUDIO_CHANNEL_OUT_MONO ? 1 : 2; }

static int set_config(BeqContext *c, const effect_config_t *cfg) {
    if (cfg->inputCfg.samplingRate != cfg->outputCfg.samplingRate) return -EINVAL;
    if (cfg->inputCfg.channels != cfg->outputCfg.channels) return -EINVAL;
    if (cfg->inputCfg.format != cfg->outputCfg.format) return -EINVAL;
    if (cfg->inputCfg.channels != AUDIO_CHANNEL_OUT_STEREO &&
            cfg->inputCfg.channels != AUDIO_CHANNEL_OUT_MONO) return -EINVAL;
    if (cfg->inputCfg.format != AUDIO_FORMAT_PCM_16_BIT &&
            cfg->inputCfg.format != AUDIO_FORMAT_PCM_FLOAT) return -EINVAL;
    if (cfg->outputCfg.accessMode != EFFECT_BUFFER_ACCESS_WRITE &&
            cfg->outputCfg.accessMode != EFFECT_BUFFER_ACCESS_ACCUMULATE) return -EINVAL;
    uint32_t old = c->eq.rate;
    c->config = *cfg;
    if (cfg->inputCfg.samplingRate != old) beq_set_rate(&c->eq, cfg->inputCfg.samplingRate);
    ALOGV("config %u Hz, format %d, %d ch", cfg->inputCfg.samplingRate, cfg->inputCfg.format,
          channels_of(cfg->inputCfg.channels));
    return 0;
}

static void default_config(BeqContext *c) {
    effect_config_t *cfg = &c->config;
    memset(cfg, 0, sizeof(*cfg));
    cfg->inputCfg.accessMode = EFFECT_BUFFER_ACCESS_READ;
    cfg->inputCfg.channels = AUDIO_CHANNEL_OUT_STEREO;
    cfg->inputCfg.format = AUDIO_FORMAT_PCM_16_BIT;
    cfg->inputCfg.samplingRate = 44100;
    cfg->inputCfg.mask = EFFECT_CONFIG_ALL;
    cfg->outputCfg = cfg->inputCfg;
    cfg->outputCfg.accessMode = EFFECT_BUFFER_ACCESS_WRITE;
}

// ---- effect interface ----

static int32_t Beq_Process(effect_handle_t self, audio_buffer_t *in, audio_buffer_t *out) {
    BeqContext *c = (BeqContext *)self;
    if (c == NULL || in == NULL || out == NULL || in->raw == NULL || out->raw == NULL ||
            in->frameCount != out->frameCount) {
        return -EINVAL;
    }
    if (c->state != ST_ACTIVE) return -ENODATA;
    int ch = channels_of(c->config.inputCfg.channels);
    int acc = c->config.outputCfg.accessMode == EFFECT_BUFFER_ACCESS_ACCUMULATE;
    if (c->config.inputCfg.format == AUDIO_FORMAT_PCM_FLOAT) {
        beq_process_f32(&c->eq, (const float *)in->raw, (float *)out->raw, in->frameCount, ch, acc);
    } else {
        beq_process_s16(&c->eq, in->s16, out->s16, in->frameCount, ch, acc);
    }
    return 0;
}

static int set_param(BeqContext *c, const effect_param_t *p) {
    if (p->psize != sizeof(int32_t)) return -EINVAL;
    int32_t key;
    memcpy(&key, p->data, sizeof(key));
    if (key != BEQ_PARAM_CURVE) return -EINVAL;
    beq_curve_t curve;
    int r = beq_parse(p->data + sizeof(int32_t), p->vsize, &curve);
    if (r != 0) {
        ALOGW("curve rejected (%u bytes)", p->vsize);
        return r;
    }
    beq_set_curve(&c->eq, &curve);
    ALOGD("curve: %s, preamp %.1f dB, %d bands, %d filters at %u Hz",
          curve.enabled ? "on" : "off", curve.preamp_db, curve.n, c->eq.nb, c->eq.rate);
    return 0;
}

// fills p->vsize and the value; p->status set by the caller
static int get_param(BeqContext *c, effect_param_t *p, uint32_t room) {
    if (p->psize != sizeof(int32_t)) return -EINVAL;
    int32_t key;
    memcpy(&key, p->data, sizeof(key));
    uint8_t *v = (uint8_t *)p->data + sizeof(int32_t); // psize is 4: already int aligned
    if (key == BEQ_PARAM_CURVE) {
        uint32_t n = beq_write(&c->eq, v, room);
        if (n == 0) return -EINVAL;
        p->vsize = n;
        return 0;
    }
    if (key == BEQ_PARAM_STATE) {
        int32_t s[3] = { c->eq.active, c->eq.nb, (int32_t)c->eq.rate };
        if (room < sizeof(s)) return -EINVAL;
        memcpy(v, s, sizeof(s));
        p->vsize = sizeof(s);
        return 0;
    }
    return -EINVAL;
}

static int32_t Beq_Command(effect_handle_t self, uint32_t cmd, uint32_t cmdSize, void *cmdData,
                           uint32_t *replySize, void *replyData) {
    BeqContext *c = (BeqContext *)self;
    if (c == NULL || c->state == ST_UNINIT) return -EINVAL;
    switch (cmd) {
    case EFFECT_CMD_INIT:
        if (replyData == NULL || replySize == NULL || *replySize != sizeof(int)) return -EINVAL;
        beq_reset(&c->eq);
        *(int *)replyData = 0;
        break;
    case EFFECT_CMD_SET_CONFIG:
        if (cmdData == NULL || cmdSize != sizeof(effect_config_t) || replyData == NULL ||
                replySize == NULL || *replySize != sizeof(int)) return -EINVAL;
        *(int *)replyData = set_config(c, (const effect_config_t *)cmdData);
        break;
    case EFFECT_CMD_GET_CONFIG:
        if (replyData == NULL || replySize == NULL || *replySize != sizeof(effect_config_t))
            return -EINVAL;
        memcpy(replyData, &c->config, sizeof(effect_config_t));
        break;
    case EFFECT_CMD_RESET:
        beq_reset(&c->eq);
        break;
    case EFFECT_CMD_ENABLE:
    case EFFECT_CMD_DISABLE:
        if (replyData == NULL || replySize == NULL || *replySize != sizeof(int)) return -EINVAL;
        if (cmd == EFFECT_CMD_ENABLE && c->state != ST_ACTIVE) beq_reset(&c->eq);
        c->state = cmd == EFFECT_CMD_ENABLE ? ST_ACTIVE : ST_READY;
        *(int *)replyData = 0;
        break;
    case EFFECT_CMD_SET_PARAM: {
        if (cmdData == NULL || cmdSize < sizeof(effect_param_t) || replyData == NULL ||
                replySize == NULL || *replySize != sizeof(int32_t)) return -EINVAL;
        const effect_param_t *p = (const effect_param_t *)cmdData;
        if (p->psize > cmdSize - sizeof(effect_param_t) ||
                p->vsize > cmdSize - sizeof(effect_param_t) - p->psize) return -EINVAL;
        *(int32_t *)replyData = set_param(c, p);
        break;
    }
    case EFFECT_CMD_GET_PARAM: {
        if (cmdData == NULL || cmdSize < sizeof(effect_param_t) + sizeof(int32_t) ||
                replyData == NULL || replySize == NULL ||
                *replySize < sizeof(effect_param_t) + sizeof(int32_t)) return -EINVAL;
        const effect_param_t *q = (const effect_param_t *)cmdData;
        if (q->psize != sizeof(int32_t)) return -EINVAL;
        effect_param_t *p = (effect_param_t *)replyData;
        memcpy(p, q, sizeof(effect_param_t) + sizeof(int32_t));
        uint32_t room = *replySize - sizeof(effect_param_t) - sizeof(int32_t);
        p->status = get_param(c, p, room);
        if (p->status != 0) p->vsize = 0;
        *replySize = sizeof(effect_param_t) + sizeof(int32_t) + p->vsize;
        break;
    }
    case EFFECT_CMD_SET_DEVICE:
    case EFFECT_CMD_SET_VOLUME:
    case EFFECT_CMD_SET_AUDIO_MODE:
    case EFFECT_CMD_SET_INPUT_DEVICE:
    case EFFECT_CMD_SET_AUDIO_SOURCE:
        // the same curve for every output; volume is not ours
        break;
    default:
        ALOGV("command %u not supported", cmd);
        return -EINVAL;
    }
    return 0;
}

static int32_t Beq_GetDescriptor(effect_handle_t self, effect_descriptor_t *d) {
    if (self == NULL || d == NULL) return -EINVAL;
    *d = gDescriptor;
    return 0;
}

static const struct effect_interface_s gInterface = {
    Beq_Process,
    Beq_Command,
    Beq_GetDescriptor,
    NULL,
};

// ---- library interface ----

static int32_t BeqLib_Create(const effect_uuid_t *uuid, int32_t session, int32_t io,
                             effect_handle_t *handle) {
    if (uuid == NULL || handle == NULL || !same_uuid(uuid, &gDescriptor.uuid)) return -EINVAL;
    BeqContext *c = (BeqContext *)calloc(1, sizeof(BeqContext));
    if (c == NULL) return -ENOMEM;
    c->itfe = &gInterface;
    beq_init(&c->eq, 44100);
    default_config(c);
    c->state = ST_READY;
    *handle = (effect_handle_t)c;
    ALOGD("created for session %d, io %d", session, io);
    return 0;
}

static int32_t BeqLib_Release(effect_handle_t handle) {
    BeqContext *c = (BeqContext *)handle;
    if (c == NULL) return -EINVAL;
    c->state = ST_UNINIT;
    free(c);
    return 0;
}

static int32_t BeqLib_GetDescriptor(const effect_uuid_t *uuid, effect_descriptor_t *d) {
    if (uuid == NULL || d == NULL || !same_uuid(uuid, &gDescriptor.uuid)) return -EINVAL;
    *d = gDescriptor;
    return 0;
}

__attribute__((visibility("default")))
audio_effect_library_t AUDIO_EFFECT_LIBRARY_INFO_SYM = {
    .tag = AUDIO_EFFECT_LIBRARY_TAG,
    .version = EFFECT_LIBRARY_API_VERSION,
    .name = "Bidhata EQ Library",
    .implementor = "Bidhata-Q5",
    .create_effect = BeqLib_Create,
    .release_effect = BeqLib_Release,
    .get_descriptor = BeqLib_GetDescriptor,
};
