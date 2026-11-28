LOCAL_PATH := $(call my-dir)

# Bidhata EQ: system-wide equalizer on the output mix (see audio_effects.conf)
include $(CLEAR_VARS)
LOCAL_MODULE := libbidhataeq
LOCAL_MODULE_TAGS := optional
LOCAL_MODULE_RELATIVE_PATH := soundfx
LOCAL_SRC_FILES := EffectBidhataEq.c eq_core.c
LOCAL_ARM_MODE := arm
LOCAL_CFLAGS += -std=gnu99 -O2 -fvisibility=hidden -Wall -Werror -mfpu=neon
LOCAL_C_INCLUDES := $(call include-path-for, audio-effects)
LOCAL_SHARED_LIBRARIES := libcutils liblog
include $(BUILD_SHARED_LIBRARY)
